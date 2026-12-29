package com.upgradeguard.security;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private static final String SECRET = "test-only-signing-secret-with-at-least-32-bytes";

    @Test
    void shouldIssueAndValidateAccessToken() {
        JwtService service = new JwtService(JsonMapper.builder().build(), SECRET, 900);
        UUID userId = UUID.randomUUID();
        String token = service.issueAccessToken(userId, "dev@upgradeguard.dev", "USER");

        JwtService.JwtClaims claims = service.parseAndValidate(token);
        assertEquals(userId, claims.userId());
        assertEquals("dev@upgradeguard.dev", claims.email());
        assertEquals("USER", claims.role());
    }

    @Test
    void shouldRejectTamperedAndExpiredTokens() {
        JwtService service = new JwtService(JsonMapper.builder().build(), SECRET, 900);
        String token = service.issueAccessToken(UUID.randomUUID(), "dev@upgradeguard.dev", "USER");
        String tampered = token.substring(0, token.length() - 2) + "xx";
        assertThrows(IllegalArgumentException.class, () -> service.parseAndValidate(tampered));

        JwtService expiredService = new JwtService(JsonMapper.builder().build(), SECRET, -10);
        String expired = expiredService.issueAccessToken(UUID.randomUUID(), "dev@upgradeguard.dev", "USER");
        assertThrows(IllegalArgumentException.class, () -> service.parseAndValidate(expired));
    }

    @Test
    void shouldFailFastWhenSecretTooShort() {
        JwtService service = new JwtService(JsonMapper.builder().build(), "short", 900);
        assertThrows(IllegalStateException.class,
                () -> service.issueAccessToken(UUID.randomUUID(), "dev@upgradeguard.dev", "USER"));
    }
}
