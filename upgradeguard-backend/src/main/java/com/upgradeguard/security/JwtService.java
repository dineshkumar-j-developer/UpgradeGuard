package com.upgradeguard.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

@Service
public class JwtService {

    private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private final JsonMapper jsonMapper;
    private final byte[] signingKey;
    private final long accessTokenTtlSeconds;

    public JwtService(
            JsonMapper jsonMapper,
            @Value("${upgradeguard.auth.jwt-secret:}") String jwtSecret,
            @Value("${upgradeguard.auth.access-token-ttl-seconds:900}") long accessTokenTtlSeconds
    ) {
        this.jsonMapper = jsonMapper;
        this.signingKey = jwtSecret == null ? new byte[0] : jwtSecret.getBytes(StandardCharsets.UTF_8);
        this.accessTokenTtlSeconds = accessTokenTtlSeconds;
    }

    public String issueAccessToken(UUID userId, String email, String role) {
        ensureSecretConfigured();
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(accessTokenTtlSeconds);
        Map<String, Object> payload = Map.of(
                "sub", userId.toString(),
                "email", email,
                "role", role,
                "jti", UUID.randomUUID().toString(),
                "iat", now.getEpochSecond(),
                "exp", exp.getEpochSecond()
        );
        String headerB64 = URL_ENCODER.encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8));
        String payloadB64 = URL_ENCODER.encodeToString(jsonMapper.writeValueAsBytes(payload));
        String signingInput = headerB64 + "." + payloadB64;
        String signatureB64 = URL_ENCODER.encodeToString(hmacSha256(signingInput));
        return signingInput + "." + signatureB64;
    }

    public JwtClaims parseAndValidate(String token) {
        ensureSecretConfigured();
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Missing JWT");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Malformed JWT");
        }
        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSig = hmacSha256(signingInput);
        byte[] actualSig = URL_DECODER.decode(parts[2]);
        if (!MessageDigest.isEqual(expectedSig, actualSig)) {
            throw new IllegalArgumentException("Invalid JWT signature");
        }
        byte[] payloadBytes = URL_DECODER.decode(parts[1]);
        Map<String, Object> claims = jsonMapper.readValue(payloadBytes, new TypeReference<>() {});
        long exp = ((Number) claims.get("exp")).longValue();
        if (Instant.now().getEpochSecond() >= exp) {
            throw new IllegalArgumentException("Expired JWT");
        }
        UUID userId = UUID.fromString((String) claims.get("sub"));
        String email = (String) claims.get("email");
        String role = (String) claims.get("role");
        return new JwtClaims(userId, email, role);
    }

    public long getAccessTokenTtlSeconds() {
        return accessTokenTtlSeconds;
    }

    private void ensureSecretConfigured() {
        if (signingKey.length < 32) {
            throw new IllegalStateException("JWT_SIGNING_SECRET must be configured with at least 32 bytes.");
        }
    }

    private byte[] hmacSha256(String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", ex);
        }
    }

    public record JwtClaims(UUID userId, String email, String role) {
    }
}
