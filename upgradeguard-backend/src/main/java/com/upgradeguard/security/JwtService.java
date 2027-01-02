package com.upgradeguard.security;

import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Issues and strictly validates HS256 JWT access tokens with:
 * <ul>
 *   <li>Header validation ({@code alg=HS256}, {@code typ=JWT}, optional {@code kid}).</li>
 *   <li>Claim validation ({@code iss}, {@code aud}, {@code token_type=access}, {@code sub}, {@code iat}, {@code exp}, {@code jti}).</li>
 *   <li>Signing-key rotation support via active key id ({@code kid}) and retired verification keys.</li>
 * </ul>
 */
@Service
public class JwtService {

    public static final String EXPECTED_TOKEN_TYPE = "access";
    public static final String DEFAULT_ISSUER = "upgradeguard";
    public static final String DEFAULT_AUDIENCE = "upgradeguard-api";
    public static final String DEFAULT_KEY_ID = "v1";

    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final long MAX_CLOCK_SKEW_SECONDS = 30L;

    private final JsonMapper jsonMapper;
    private final String activeKeyId;
    private final byte[] signingKey;
    private final Map<String, byte[]> verificationKeys;
    private final String issuer;
    private final String audience;
    private final long accessTokenTtlSeconds;

    public JwtService(
            JsonMapper jsonMapper,
            String jwtSecret,
            long accessTokenTtlSeconds
    ) {
        this(jsonMapper, jwtSecret, DEFAULT_KEY_ID, "", DEFAULT_ISSUER, DEFAULT_AUDIENCE, accessTokenTtlSeconds);
    }

    @Autowired
    public JwtService(
            JsonMapper jsonMapper,
            @Value("${upgradeguard.auth.jwt-secret:}") String jwtSecret,
            @Value("${upgradeguard.auth.jwt-key-id:v1}") String activeKeyId,
            @Value("${upgradeguard.auth.jwt-previous-secrets:}") String previousSecretsConfig,
            @Value("${upgradeguard.auth.jwt-issuer:upgradeguard}") String issuer,
            @Value("${upgradeguard.auth.jwt-audience:upgradeguard-api}") String audience,
            @Value("${upgradeguard.auth.access-token-ttl-seconds:900}") long accessTokenTtlSeconds
    ) {
        this.jsonMapper = jsonMapper;
        this.activeKeyId = (activeKeyId == null || activeKeyId.isBlank()) ? DEFAULT_KEY_ID : activeKeyId.trim();
        this.signingKey = jwtSecret == null ? new byte[0] : jwtSecret.getBytes(StandardCharsets.UTF_8);
        this.issuer = (issuer == null || issuer.isBlank()) ? DEFAULT_ISSUER : issuer.trim();
        this.audience = (audience == null || audience.isBlank()) ? DEFAULT_AUDIENCE : audience.trim();
        this.accessTokenTtlSeconds = accessTokenTtlSeconds;

        Map<String, byte[]> keys = new LinkedHashMap<>();
        if (this.signingKey.length >= 32) {
            keys.put(this.activeKeyId, this.signingKey);
        }
        if (previousSecretsConfig != null && !previousSecretsConfig.isBlank()) {
            for (String entry : previousSecretsConfig.split(",")) {
                String trimmed = entry.trim();
                int eq = trimmed.indexOf('=');
                if (eq > 0 && eq < trimmed.length() - 1) {
                    String kid = trimmed.substring(0, eq).trim();
                    byte[] secret = trimmed.substring(eq + 1).trim().getBytes(StandardCharsets.UTF_8);
                    if (!kid.isBlank() && secret.length >= 32) {
                        keys.putIfAbsent(kid, secret);
                    }
                }
            }
        }
        this.verificationKeys = Map.copyOf(keys);
    }

    public String issueAccessToken(UUID userId, String email, String role) {
        ensureSecretConfigured();
        if (userId == null) {
            throw new IllegalArgumentException("userId must not be null");
        }
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(accessTokenTtlSeconds);
        Map<String, Object> header = Map.of(
                "alg", "HS256",
                "typ", "JWT",
                "kid", activeKeyId
        );
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", issuer);
        payload.put("aud", audience);
        payload.put("token_type", EXPECTED_TOKEN_TYPE);
        payload.put("sub", userId.toString());
        payload.put("email", email == null ? "" : email);
        payload.put("role", role == null ? "USER" : role);
        payload.put("jti", UUID.randomUUID().toString());
        payload.put("iat", now.getEpochSecond());
        payload.put("exp", exp.getEpochSecond());

        String headerB64 = URL_ENCODER.encodeToString(jsonMapper.writeValueAsBytes(header));
        String payloadB64 = URL_ENCODER.encodeToString(jsonMapper.writeValueAsBytes(payload));
        String signingInput = headerB64 + "." + payloadB64;
        String signatureB64 = URL_ENCODER.encodeToString(hmacSha256(signingKey, signingInput));
        return signingInput + "." + signatureB64;
    }

    public JwtClaims parseAndValidate(String token) {
        ensureSecretConfigured();
        if (token == null || token.isBlank() || token.length() > 4096) {
            throw new IllegalArgumentException("Missing or oversized JWT");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
            throw new IllegalArgumentException("Malformed JWT");
        }

        // 1. Validate header strictly (prevents alg=none and algorithm-confusion attacks).
        final Map<String, Object> header;
        try {
            byte[] headerBytes = URL_DECODER.decode(parts[0]);
            header = jsonMapper.readValue(headerBytes, new TypeReference<>() {});
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Malformed JWT header");
        }
        if (!"HS256".equals(header.get("alg"))) {
            throw new IllegalArgumentException("Unsupported JWT algorithm");
        }
        if (!"JWT".equals(header.get("typ"))) {
            throw new IllegalArgumentException("Invalid JWT typ header");
        }

        // 2. Select verification key by kid (supports rotation across active + previous secrets).
        Object kidObj = header.get("kid");
        byte[] verifyKey;
        if (kidObj instanceof String kid && !kid.isBlank()) {
            verifyKey = verificationKeys.get(kid);
            if (verifyKey == null) {
                throw new IllegalArgumentException("Unknown JWT signing key id");
            }
        } else {
            // Backward compatibility for legacy tokens without kid — verify with active key only.
            verifyKey = signingKey;
        }

        // 3. Verify HMAC-SHA256 signature in constant time.
        final byte[] actualSig;
        try {
            actualSig = URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Malformed JWT signature encoding");
        }
        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSig = hmacSha256(verifyKey, signingInput);
        if (!MessageDigest.isEqual(expectedSig, actualSig)) {
            throw new IllegalArgumentException("Invalid JWT signature");
        }

        // 4. Parse and strictly validate required claims.
        final Map<String, Object> claims;
        try {
            byte[] payloadBytes = URL_DECODER.decode(parts[1]);
            claims = jsonMapper.readValue(payloadBytes, new TypeReference<>() {});
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Malformed JWT payload");
        }

        if (!issuer.equals(claims.get("iss"))) {
            throw new IllegalArgumentException("Invalid JWT issuer");
        }
        if (!matchesAudience(claims.get("aud"))) {
            throw new IllegalArgumentException("Invalid JWT audience");
        }
        if (!EXPECTED_TOKEN_TYPE.equals(claims.get("token_type"))) {
            throw new IllegalArgumentException("Invalid JWT token type");
        }
        Object jtiObj = claims.get("jti");
        if (!(jtiObj instanceof String jti) || jti.isBlank()) {
            throw new IllegalArgumentException("Missing JWT jti claim");
        }
        Object iatObj = claims.get("iat");
        Object expObj = claims.get("exp");
        if (!(iatObj instanceof Number iatNum) || !(expObj instanceof Number expNum)) {
            throw new IllegalArgumentException("Missing JWT iat/exp claims");
        }
        long nowEpoch = Instant.now().getEpochSecond();
        long iat = iatNum.longValue();
        long exp = expNum.longValue();
        if (exp <= iat) {
            throw new IllegalArgumentException("Invalid JWT lifetime window");
        }
        if (iat > nowEpoch + MAX_CLOCK_SKEW_SECONDS) {
            throw new IllegalArgumentException("JWT issued in the future");
        }
        if (nowEpoch >= exp) {
            throw new IllegalArgumentException("Expired JWT");
        }
        Object subObj = claims.get("sub");
        if (!(subObj instanceof String sub) || sub.isBlank()) {
            throw new IllegalArgumentException("Missing JWT subject");
        }
        final UUID userId;
        try {
            userId = UUID.fromString(sub);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid JWT subject identifier");
        }

        String email = claims.get("email") instanceof String e ? e : "";
        String role = claims.get("role") instanceof String r && !r.isBlank() ? r : "USER";
        return new JwtClaims(userId, email, role);
    }

    public long getAccessTokenTtlSeconds() {
        return accessTokenTtlSeconds;
    }

    public String getActiveKeyId() {
        return activeKeyId;
    }

    public String getIssuer() {
        return issuer;
    }

    public String getAudience() {
        return audience;
    }

    private boolean matchesAudience(Object audClaim) {
        if (audClaim instanceof String s) {
            return audience.equals(s);
        }
        if (audClaim instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (audience.equals(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void ensureSecretConfigured() {
        if (signingKey.length < 32) {
            throw new IllegalStateException("JWT_SIGNING_SECRET must be configured with at least 32 bytes.");
        }
    }

    private byte[] hmacSha256(byte[] key, String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", ex);
        }
    }

    public record JwtClaims(UUID userId, String email, String role) {
    }
}
