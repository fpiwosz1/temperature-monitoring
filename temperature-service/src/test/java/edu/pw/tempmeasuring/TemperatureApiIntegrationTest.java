package edu.pw.tempmeasuring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import edu.pw.tempmeasuring.adapters.out.persistence.MeasurementRepository;
import edu.pw.tempmeasuring.adapters.out.persistence.SeriesRepository;
import edu.pw.tempmeasuring.domain.model.MeasurementEntity;
import edu.pw.tempmeasuring.domain.model.SeriesEntity;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import io.micronaut.core.type.Argument;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;

@Testcontainers(disabledWithoutDocker = true)
@MicronautTest(transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TemperatureApiIntegrationTest implements TestPropertyProvider {

    private static final String JWT_SECRET = "integration-test-secret-that-is-long-enough-for-hs256";

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine")
            .withCopyFileToContainer(MountableFile.forHostPath("../infrastructure/database/init.sql"),
                    "/docker-entrypoint-initdb.d/01-init.sql");

    @Inject
    @Client("/")
    HttpClient client;

    @Inject
    SeriesRepository seriesRepository;

    @Inject
    MeasurementRepository measurementRepository;

    @Override
    public Map<String, String> getProperties() {
        POSTGRES.start();
        return Map.of(
                "datasources.default.url", POSTGRES.getJdbcUrl(),
                "datasources.default.username", POSTGRES.getUsername(),
                "datasources.default.password", POSTGRES.getPassword(),
                "datasources.default.driverClassName", "org.postgresql.Driver",
                "datasources.default.db-type", "postgresql",
                "jwt.secret", JWT_SECRET);
    }

    @Test
    void writesRequireAValidAccessToken() {
        Map<String, Object> body = seriesBody("Auth check", 0, 10, "#1E90FF");

        assertEquals(HttpStatus.UNAUTHORIZED,
                statusOf(HttpRequest.POST("/api/v1/series", body)
                        .bearerAuth("not-a-jwt")));
        assertEquals(HttpStatus.UNAUTHORIZED,
                statusOf(HttpRequest.POST("/api/v1/series", body)
                        .bearerAuth(token("refresh"))));
        assertEquals(HttpStatus.CREATED,
                statusOf(HttpRequest.POST("/api/v1/series", body)
                        .bearerAuth(token("access"))));
    }

    @Test
    void seriesWithAnInvalidRangeOrColorIsRejected() {
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(authorizedPost("/api/v1/series",
                seriesBody("Empty range", 10, 10, "#1E90FF"))));
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(authorizedPost("/api/v1/series",
                seriesBody("Named color", 0, 10, "blue"))));
    }

    @Test
    void measurementsOutsideTheSeriesRangeAreRejected() {
        long seriesId = createSeries("Range check", 0, 10);

        assertEquals(HttpStatus.CREATED, createMeasurement(seriesId, 5.5, "2026-01-01T10:00:00Z"));
        assertEquals(HttpStatus.BAD_REQUEST, createMeasurement(seriesId, 10.5, "2026-01-01T11:00:00Z"));
    }

    @Test
    void measurementsCanBeFilteredBySeriesWithAnOptionalTimeRange() {
        long kitchen = createSeries("Kitchen", -10, 40);
        long garage = createSeries("Garage", -10, 40);
        createMeasurement(kitchen, 20.0, "2026-02-01T08:00:00Z");
        createMeasurement(kitchen, 21.0, "2026-02-01T09:00:00Z");
        createMeasurement(kitchen, 22.0, "2026-02-01T10:00:00Z");
        createMeasurement(garage, 5.0, "2026-02-01T09:00:00Z");

        assertEquals(List.of(21.0, 22.0), measurementValues(
                "seriesIds=" + kitchen + "&from=2026-02-01T08:30:00Z&to=2026-02-01T10:00:00Z"));
        assertEquals(List.of(20.0, 21.0, 22.0), measurementValues("seriesIds=" + kitchen));
    }

    @Test
    void deletingASeriesAlsoDeletesItsMeasurements() {
        long seriesId = createSeries("To delete", 0, 100);
        createMeasurement(seriesId, 50.0, "2026-03-01T12:00:00Z");

        assertEquals(HttpStatus.NO_CONTENT,
                statusOf(HttpRequest.DELETE("/api/v1/series/" + seriesId)
                        .bearerAuth(token("access"))));
        assertTrue(measurementValues("seriesIds=" + seriesId).isEmpty());
    }

    @Test
    void databaseTriggerRejectsOutOfRangeValuesThatBypassTheService() {
        SeriesEntity series = seriesRepository.save(new SeriesEntity("Trigger check", "repository test",
                new BigDecimal("0.00"), new BigDecimal("10.00"), "#1E90FF", "°C"));
        MeasurementEntity outOfRange = new MeasurementEntity(series, new BigDecimal("99.00"),
                OffsetDateTime.parse("2026-04-01T12:00:00Z"), "written directly through the repository");

        Exception e = assertThrows(Exception.class, () -> measurementRepository.save(outOfRange));

        assertTrue(messageChain(e).contains("outside the allowed range"));
    }

    private long createSeries(String name, double min, double max) {
        Map<String, Object> created = client.toBlocking()
                .retrieve(authorizedPost("/api/v1/series", seriesBody(name, min, max, "#1E90FF")),
                        Argument.mapOf(String.class, Object.class));
        return ((Number) created.get("id")).longValue();
    }

    private HttpStatus createMeasurement(long seriesId, double value, String timestamp) {
        return statusOf(authorizedPost("/api/v1/measurements",
                Map.of("seriesId", seriesId, "value", value, "timestamp", timestamp, "label", "test")));
    }

    private List<Double> measurementValues(String query) {
        List<Map<String, Object>> measurements = client.toBlocking()
                .retrieve(HttpRequest.GET("/api/v1/measurements?" + query),
                        Argument.listOf(Argument.mapOf(String.class, Object.class)));
        return measurements.stream()
                .map(m -> ((Number) m.get("value")).doubleValue())
                .toList();
    }

    private static Map<String, Object> seriesBody(String name, double min, double max, String color) {
        return Map.of("name", name, "description", "integration test", "minValue", min, "maxValue", max,
                "color", color, "unit", "°C");
    }

    private static MutableHttpRequest<?> authorizedPost(String uri, Object body) {
        return HttpRequest.POST(uri, body)
                .bearerAuth(token("access"));
    }

    private static String token(String type) {
        return Jwts.builder()
                .setSubject("1")
                .claim("type", type)
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();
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

    private static String messageChain(Throwable t) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = t; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage())
                    .append('\n');
        }
        return messages.toString();
    }
}
