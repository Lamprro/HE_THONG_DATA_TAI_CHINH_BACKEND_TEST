package com.hethongdata.taichinh.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class AuthDtos {
    private AuthDtos() {}

    public record LoginRequest(@NotBlank @Size(max = 100) String username,
            @NotBlank @Size(max = 72) String password) {
        @Override public String toString() { return "LoginRequest[redacted]"; }
    }

    public record RegisterRequest(
            @NotBlank @Size(min = 3, max = 100) @Pattern(regexp = "^[a-zA-Z0-9._-]+$") String username,
            @NotBlank @Size(min = 6, max = 72) String password,
            @Email @Size(max = 255) String email) {
        @Override public String toString() { return "RegisterRequest[redacted]"; }
    }

    public record LoginResponse(String accessToken, String tokenType, Instant expiresAt, CurrentUserResponse user) {
        @Override public String toString() { return "LoginResponse[redacted]"; }
    }

    public record CurrentUserResponse(boolean authenticated, String username, String email, List<String> authorities) {}
}
