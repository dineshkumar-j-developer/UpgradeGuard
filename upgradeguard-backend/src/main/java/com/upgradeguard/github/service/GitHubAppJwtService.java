package com.upgradeguard.github.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

@Service
public class GitHubAppJwtService {

    private static final String HEADER_JSON = "{\"alg\":\"RS256\",\"typ\":\"JWT\"}";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final JsonMapper jsonMapper;
    private final String appId;
    private final String privateKeyPem;

    public GitHubAppJwtService(
            JsonMapper jsonMapper,
            @Value("${upgradeguard.github.app-id:}") String appId,
            @Value("${upgradeguard.github.app-private-key:}") String privateKeyPem
    ) {
        this.jsonMapper = jsonMapper;
        this.appId = appId == null ? "" : appId.trim();
        this.privateKeyPem = privateKeyPem == null ? "" : privateKeyPem.replace("\\n", "\n").trim();
    }

    public String createAppJwt() {
        if (appId.isBlank() || privateKeyPem.isBlank()) {
            throw new IllegalStateException("GITHUB_APP_ID and GITHUB_APP_PRIVATE_KEY must be configured.");
        }
        Instant now = Instant.now();
        Map<String, Object> payload = Map.of(
                "iat", now.minusSeconds(60).getEpochSecond(),
                "exp", now.plusSeconds(540).getEpochSecond(),
                "iss", appId
        );
        String headerB64 = URL_ENCODER.encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8));
        String payloadB64 = URL_ENCODER.encodeToString(jsonMapper.writeValueAsBytes(payload));
        String signingInput = headerB64 + "." + payloadB64;
        byte[] signature = signRs256(signingInput, parsePrivateKey(privateKeyPem));
        return signingInput + "." + URL_ENCODER.encodeToString(signature);
    }

    private PrivateKey parsePrivateKey(String pem) {
        try {
            String normalized = pem
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] der = Base64.getDecoder().decode(normalized);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception ex) {
            throw new IllegalStateException("GITHUB_APP_PRIVATE_KEY must be a valid PKCS#8 RSA PEM private key.", ex);
        }
    }

    private byte[] signRs256(String input, PrivateKey key) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key);
            signature.update(input.getBytes(StandardCharsets.UTF_8));
            return signature.sign();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign GitHub App RS256 JWT", ex);
        }
    }
}
