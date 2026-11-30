package edu.pw.auth.application;

import edu.pw.auth.domain.model.UserEntity;

public interface AuthUseCase {

    UserEntity register(String username, String password);

    AuthTokens login(String username, String password);

    AuthTokens refresh(String refreshToken);

    void changePassword(Long userId, String oldPassword, String newPassword);
}
