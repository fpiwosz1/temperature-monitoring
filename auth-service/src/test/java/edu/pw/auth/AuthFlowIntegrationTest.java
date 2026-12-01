package edu.pw.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import edu.pw.auth.adapters.in.web.dto.ChangePasswordRequest;
import edu.pw.auth.adapters.in.web.dto.LoginRequest;
import edu.pw.auth.adapters.in.web.dto.RegisterRequest;
import edu.pw.auth.adapters.out.persistence.UserRepository;
import io.micronaut.core.type.Argument;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.http.cookie.Cookie;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;

@Testcontainers(disabledWithoutDocker = true)
@MicronautTest(transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthFlowIntegrationTest implements TestPropertyProvider {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine")
            .withCopyFileToContainer(MountableFile.forHostPath("../infrastructure/database/init.sql"),
                    "/docker-entrypoint-initdb.d/01-init.sql");

    private static final String AUTH = "/api/v1/auth";
    private static final String PASSWORD = "s3cret-password";

    @Inject
    @Client("/")
    HttpClient client;

    @Inject
    UserRepository userRepository;

    @Override
    public Map<String, String> getProperties() {
        POSTGRES.start();
        return Map.of(
                "datasources.default.url", POSTGRES.getJdbcUrl(),
                "datasources.default.username", POSTGRES.getUsername(),
                "datasources.default.password", POSTGRES.getPassword(),
                "datasources.default.driverClassName", "org.postgresql.Driver",
                "datasources.default.db-type", "postgresql",
                "jwt.secret", "integration-test-secret-that-is-long-enough-for-hs256",
                "jwt.access-token-expiration-ms", "900000",
                "jwt.refresh-token-expiration-ms", "604800000",
                "auth.cookie.path", "/");
    }

    @Test
    void loginReturnsTheAccessTokenInTheBodyAndTheRefreshTokenOnlyAsAnHttpOnlyCookie() {
        String username = registerNewUser();

        HttpResponse<Map<String, Object>> response = login(username, PASSWORD);

        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.body()
                .get("accessToken"));
        assertFalse(response.body()
                .containsKey("refreshToken"));
        assertTrue(refreshSetCookie(response).toLowerCase()
                .contains("httponly"));
    }

    @Test
    void refreshCookieIssuesANewAccessToken() {
        String username = registerNewUser();
        String refreshToken = refreshTokenFrom(login(username, PASSWORD));

        HttpResponse<Map<String, Object>> response = client.toBlocking()
                .exchange(HttpRequest.POST(AUTH + "/refresh", Map.of())
                        .cookie(Cookie.of("refreshToken", refreshToken)), Argument.mapOf(String.class, Object.class));

        assertEquals(HttpStatus.OK, response.getStatus());
        assertNotNull(response.body()
                .get("accessToken"));
    }

    @Test
    void refreshTokenIsRejectedAsABearerToken() {
        String username = registerNewUser();
        HttpResponse<Map<String, Object>> login = login(username, PASSWORD);
        String accessToken = (String) login.body()
                .get("accessToken");
        String refreshToken = refreshTokenFrom(login);
        ChangePasswordRequest change = new ChangePasswordRequest(PASSWORD, "new-s3cret-password");

        assertEquals(HttpStatus.UNAUTHORIZED,
                statusOf(HttpRequest.POST(AUTH + "/change-password", change)
                        .bearerAuth(refreshToken)));
        assertEquals(HttpStatus.NO_CONTENT,
                statusOf(HttpRequest.POST(AUTH + "/change-password", change)
                        .bearerAuth(accessToken)));
        assertEquals(HttpStatus.OK, login(username, "new-s3cret-password").getStatus());
    }

    @Test
    void accessTokenIsRejectedAsARefreshToken() {
        String username = registerNewUser();
        String accessToken = (String) login(username, PASSWORD).body()
                .get("accessToken");

        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.POST(AUTH + "/refresh", Map.of())
                .cookie(Cookie.of("refreshToken", accessToken))));
    }

    @Test
    void wrongPasswordAndDuplicateUsernameAreRejected() {
        String username = registerNewUser();

        assertEquals(HttpStatus.UNAUTHORIZED,
                statusOf(HttpRequest.POST(AUTH + "/login", new LoginRequest(username, "wrong-password"))));
        assertEquals(HttpStatus.BAD_REQUEST,
                statusOf(HttpRequest.POST(AUTH + "/register", new RegisterRequest(username, "another-password"))));
    }

    @Test
    void passwordsAreStoredAsBcryptHashes() {
        String username = registerNewUser();

        String hash = userRepository.findByUsername(username)
                .orElseThrow()
                .getPasswordHash();

        assertTrue(hash.startsWith("$2a$12$"));
        assertNotEquals(PASSWORD, hash);
    }

    @Test
    void logoutExpiresTheRefreshCookie() {
        HttpResponse<?> response = client.toBlocking()
                .exchange(HttpRequest.POST(AUTH + "/logout", Map.of()));

        assertEquals(HttpStatus.NO_CONTENT, response.getStatus());
        assertTrue(refreshSetCookie(response).contains("Max-Age=0"));
    }

    private String registerNewUser() {
        String username = "user-" + UUID.randomUUID()
                .toString()
                .substring(0, 8);
        HttpResponse<?> response = client.toBlocking()
                .exchange(HttpRequest.POST(AUTH + "/register", new RegisterRequest(username, PASSWORD)));
        assertEquals(HttpStatus.CREATED, response.getStatus());
        return username;
    }

    private HttpResponse<Map<String, Object>> login(String username, String password) {
        return client.toBlocking()
                .exchange(HttpRequest.POST(AUTH + "/login", new LoginRequest(username, password)),
                        Argument.mapOf(String.class, Object.class));
    }

    private HttpStatus statusOf(MutableHttpRequest<?> request) {
        try {
            return client.toBlocking()
                    .exchange(request)
                    .getStatus();
        } catch (HttpClientResponseException e) {
            return e.getStatus();
        }
    }

    private static String refreshSetCookie(HttpResponse<?> response) {
        return response.getHeaders()
                .getAll(HttpHeaders.SET_COOKIE)
                .stream()
                .filter(header -> header.startsWith("refreshToken="))
                .findFirst()
                .orElseThrow();
    }

    private static String refreshTokenFrom(HttpResponse<?> response) {
        String header = refreshSetCookie(response);
        int end = header.indexOf(';');
        return header.substring("refreshToken=".length(), end < 0 ? header.length() : end);
    }
}
