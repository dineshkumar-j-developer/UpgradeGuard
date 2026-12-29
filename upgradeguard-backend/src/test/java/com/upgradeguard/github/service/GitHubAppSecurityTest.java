package com.upgradeguard.github.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class GitHubAppSecurityTest {

    @Test
    void shouldEncryptAndDecryptTokensWithRandomIv() {
        String base64Key = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        TokenEncryptionService service = new TokenEncryptionService(base64Key);

        String cipher1 = service.encrypt("ghu_secret_token_value");
        String cipher2 = service.encrypt("ghu_secret_token_value");
        assertNotEquals(cipher1, cipher2);
        assertEquals("ghu_secret_token_value", service.decrypt(cipher1));
        assertEquals("ghu_secret_token_value", service.decrypt(cipher2));
    }

    @Test
    void shouldSignValidRs256GitHubAppJwt() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair kp = gen.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";

        GitHubAppJwtService jwtService = new GitHubAppJwtService(JsonMapper.builder().build(), "123456", pem);
        String jwt = jwtService.createAppJwt();
        String[] parts = jwt.split("\\.");
        assertEquals(3, parts.length);

        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(kp.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])));
    }
}
