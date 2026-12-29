package com.upgradeguard.identity.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Must be a valid email address")
            String email,

            @NotBlank(message = "Password is required")
            @Size(min = 12, max = 128, message = "Password must be between 12 and 128 characters")
            String password,

            @NotBlank(message = "Display name is required")
            @Size(max = 120, message = "Display name cannot exceed 120 characters")
            String displayName
    ) {
    }

    public record LoginRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Must be a valid email address")
            String email,

            @NotBlank(message = "Password is required")
            String password
    ) {
    }

    public record UserDto(
            UUID id,
            String email,
            String displayName,
            String status,
            Instant createdAt
    ) {
    }

    public record AuthResponse(
            String accessToken,
            String tokenType,
            long expiresInSeconds,
            UserDto user
    ) {
    }

    public record IssuedSession(
            AuthResponse response,
            String rawRefreshToken,
            long refreshTtlSeconds
    ) {
    }
}
