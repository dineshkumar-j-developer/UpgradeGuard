package com.upgradeguard.github.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AES-256-GCM token encryption with explicit key versioning and rotation (UG-SEC-011).
 *
 * <p>Ciphertext envelope format: {@code v1:<keyId>:<base64(iv + ciphertext)>}.
 * Legacy unversioned Base64 payloads remain decryptable using the active key or
 * configured retired keys for seamless backward-compatible migration.
 */
@Service
public class TokenEncryptionService {

    private static final String ENVELOPE_PREFIX = "v1:";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int REQUIRED_KEY_BYTES = 32;

    private final String activeKeyId;
    private final byte[] activeKeyBytes;
    private final Map<String, byte[]> keyring;
    private final SecureRandom secureRandom = new SecureRandom();

    public TokenEncryptionService(String keyConfig) {
        this(keyConfig, "k1", "");
    }

    @Autowired
    public TokenEncryptionService(
            @Value("${upgradeguard.github.token-encryption-key:}") String activeKeyConfig,
            @Value("${upgradeguard.github.token-encryption-key-id:k1}") String activeKeyId,
            @Value("${upgradeguard.github.token-encryption-previous-keys:}") String previousKeysConfig
    ) {
        this.activeKeyId = (activeKeyId == null || activeKeyId.isBlank()) ? "k1" : activeKeyId.trim();
        this.activeKeyBytes = decodeKey(activeKeyConfig);

        Map<String, byte[]> keys = new LinkedHashMap<>();
        if (this.activeKeyBytes.length == REQUIRED_KEY_BYTES) {
            keys.put(this.activeKeyId, this.activeKeyBytes);
        }
        if (previousKeysConfig != null && !previousKeysConfig.isBlank()) {
            for (String entry : previousKeysConfig.split(",")) {
                String trimmed = entry.trim();
                int eq = trimmed.indexOf('=');
                if (eq > 0 && eq < trimmed.length() - 1) {
                    String kid = trimmed.substring(0, eq).trim();
                    byte[] decoded = decodeKey(trimmed.substring(eq + 1).trim());
                    if (!kid.isBlank() && decoded.length == REQUIRED_KEY_BYTES) {
                        keys.putIfAbsent(kid, decoded);
                    }
                }
            }
        }
        this.keyring = Map.copyOf(keys);
    }

    public String getActiveKeyId() {
        return activeKeyId;
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        SecretKey key = requireActiveKey();
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            // Bind keyId as GCM AAD so ciphertext cannot be re-labeled under another keyId.
            cipher.updateAAD((ENVELOPE_PREFIX + activeKeyId).getBytes(StandardCharsets.UTF_8));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return ENVELOPE_PREFIX + activeKeyId + ":" + Base64.getEncoder().encodeToString(combined);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to encrypt token.");
        }
    }

    public String decrypt(String encrypted) {
        if (encrypted == null) {
            return null;
        }
        if (encrypted.startsWith(ENVELOPE_PREFIX)) {
            int secondColon = encrypted.indexOf(':', ENVELOPE_PREFIX.length());
            if (secondColon <= ENVELOPE_PREFIX.length() || secondColon >= encrypted.length() - 1) {
                throw new IllegalStateException("Malformed versioned ciphertext envelope.");
            }
            String keyId = encrypted.substring(ENVELOPE_PREFIX.length(), secondColon);
            String payloadB64 = encrypted.substring(secondColon + 1);
            byte[] keyBytes = keyring.get(keyId);
            if (keyBytes == null) {
                throw new IllegalStateException("Encryption key version not found: " + keyId);
            }
            byte[] aad = (ENVELOPE_PREFIX + keyId).getBytes(StandardCharsets.UTF_8);
            return decryptWithKey(payloadB64, new SecretKeySpec(keyBytes, "AES"), aad);
        }

        // Legacy unversioned Base64 ciphertext: try active key, then retired keys.
        if (keyring.isEmpty()) {
            throw new IllegalStateException("GITHUB_TOKEN_ENCRYPTION_KEY must be a 32-byte key (raw or Base64).");
        }
        for (byte[] keyBytes : keyring.values()) {
            try {
                return decryptWithKey(encrypted, new SecretKeySpec(keyBytes, "AES"), null);
            } catch (IllegalStateException ignored) {
                // Try next configured key.
            }
        }
        throw new IllegalStateException("Failed to decrypt token with any configured encryption key.");
    }

    /**
     * Re-encrypts an existing (legacy or old-key-version) ciphertext under the current active key.
     */
    public String rotateToActiveKey(String encrypted) {
        if (encrypted == null) {
            return null;
        }
        String plaintext = decrypt(encrypted);
        return encrypt(plaintext);
    }

    /**
     * Returns {@code true} if the ciphertext is not yet encrypted under the active key version.
     */
    public boolean needsRotation(String encrypted) {
        if (encrypted == null) {
            return false;
        }
        return !encrypted.startsWith(ENVELOPE_PREFIX + activeKeyId + ":");
    }

    private String decryptWithKey(String payloadB64, SecretKey key, byte[] aad) {
        try {
            byte[] combined = Base64.getDecoder().decode(payloadB64);
            if (combined.length <= IV_LENGTH_BYTES) {
                throw new IllegalArgumentException("Invalid encrypted token payload");
            }
            byte[] iv = new byte[IV_LENGTH_BYTES];
            byte[] ciphertext = new byte[combined.length - IV_LENGTH_BYTES];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH_BYTES);
            System.arraycopy(combined, IV_LENGTH_BYTES, ciphertext, 0, ciphertext.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            if (aad != null) {
                cipher.updateAAD(aad);
            }
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to decrypt token.");
        }
    }

    private SecretKey requireActiveKey() {
        if (activeKeyBytes.length != REQUIRED_KEY_BYTES) {
            throw new IllegalStateException("GITHUB_TOKEN_ENCRYPTION_KEY must be a 32-byte key (raw or Base64).");
        }
        return new SecretKeySpec(activeKeyBytes, "AES");
    }

    private static byte[] decodeKey(String keyConfig) {
        if (keyConfig == null || keyConfig.isBlank()) {
            return new byte[0];
        }
        try {
            return Base64.getDecoder().decode(keyConfig.trim());
        } catch (IllegalArgumentException ex) {
            return keyConfig.getBytes(StandardCharsets.UTF_8);
        }
    }
}
