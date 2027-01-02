package com.upgradeguard.security;

import com.sun.net.httpserver.HttpServer;
import com.upgradeguard.common.exception.ForbiddenException;
import com.upgradeguard.common.exception.RateLimitExceededException;
import com.upgradeguard.config.CorsConfig;
import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.github.client.BoundedResponseReader;
import com.upgradeguard.github.client.GitHubClient;
import com.upgradeguard.github.service.TokenEncryptionService;
import com.upgradeguard.identity.controller.AuthController;
import com.upgradeguard.identity.entity.User;
import com.upgradeguard.identity.repository.AuditEventRepository;
import com.upgradeguard.identity.repository.RefreshTokenRepository;
import com.upgradeguard.identity.repository.UserRepository;
import com.upgradeguard.identity.service.AuthRateLimiter;
import com.upgradeguard.identity.service.AuthService;
import com.upgradeguard.identity.service.ClientIpResolver;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.dto.ValidationResourceLimits;
import com.upgradeguard.validation.dto.ValidationStage;
import com.upgradeguard.validation.service.DockerValidationCommandBuilder;
import com.upgradeguard.validation.service.EgressPolicyValidator;
import com.upgradeguard.validation.service.ManagedRepositoryPathResolver;
import com.upgradeguard.validation.service.ValidationQuotaGuard;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Focused regression tests covering UG-SEC-002 through UG-SEC-011.
 */
class ComprehensiveSecurityRemediationTest {

    private static final String SECRET_V1 = "test-jwt-signing-value-one-not-a-real-key";
    private static final String SECRET_V2 = "test-jwt-signing-value-two-not-a-real-key";
    private static final String ENC_KEY_1 = Base64.getEncoder().encodeToString(
            "11111111111111111111111111111111".getBytes(StandardCharsets.UTF_8));
    private static final String ENC_KEY_2 = Base64.getEncoder().encodeToString(
            "22222222222222222222222222222222".getBytes(StandardCharsets.UTF_8));

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    // -----------------------------------------------------------------------
    // UG-SEC-002: Docker Host Mount Security
    // -----------------------------------------------------------------------
    @Test
    void ugSec002_shouldResolveValidManagedRepoAndRejectTraversalAndSensitivePaths(@TempDir Path tempDir) throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("managed-repos"));
        Path validRepo = Files.createDirectories(root.resolve("repo_alpha-1"));
        ManagedRepositoryPathResolver resolver = new ManagedRepositoryPathResolver(root.toString());

        assertEquals(validRepo.toRealPath(), resolver.resolveManagedRepository("repo_alpha-1"));
        assertNull(resolver.resolveManagedRepository(null));
        assertNull(resolver.resolveManagedRepository("   "));

        assertThrows(IllegalArgumentException.class, () -> resolver.resolveManagedRepository("../escape"));
        assertThrows(IllegalArgumentException.class, () -> resolver.resolveManagedRepository("..\\escape"));
        assertThrows(IllegalArgumentException.class, () -> resolver.resolveManagedRepository("/etc"));
        assertThrows(IllegalArgumentException.class, () -> resolver.resolveManagedRepository("C:\\Windows\\System32"));
        assertThrows(IllegalArgumentException.class, () -> resolver.resolveManagedRepository("repo/nested"));
        assertThrows(IllegalArgumentException.class, () -> resolver.resolveManagedRepository("repo\0evil"));
        assertThrows(IllegalArgumentException.class, () -> resolver.resolveManagedRepository("does-not-exist"));

        assertThrows(IllegalArgumentException.class, () -> resolver.rejectSensitiveHostPath(Path.of("/var/run/docker.sock"), "mount"));
        assertThrows(IllegalArgumentException.class, () -> resolver.rejectSensitiveHostPath(Path.of("/etc/passwd"), "mount"));
        assertThrows(IllegalArgumentException.class, () -> resolver.rejectSensitiveHostPath(Path.of("/proc/self/environ"), "mount"));
        assertThrows(IllegalArgumentException.class, () -> resolver.rejectSensitiveHostPath(Path.of("/dev"), "mount"));
    }

    @Test
    void ugSec002_shouldRejectSymlinkEscapeWhenSupported(@TempDir Path tempDir) throws IOException {
        Path root = Files.createDirectories(tempDir.resolve("managed-repos"));
        Path outside = Files.createDirectories(tempDir.resolve("outside-secret"));
        Path symlink = root.resolve("sym-escape");
        try {
            Files.createSymbolicLink(symlink, outside);
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            // Skip symlink creation assertion on restricted Windows accounts without Developer Mode.
            return;
        }
        ManagedRepositoryPathResolver resolver = new ManagedRepositoryPathResolver(root.toString());
        assertThrows(IllegalArgumentException.class, () -> resolver.resolveManagedRepository("sym-escape"));
    }

    // -----------------------------------------------------------------------
    // UG-SEC-003: Network Egress Controls
    // -----------------------------------------------------------------------
    @Test
    void ugSec003_shouldDefaultToOfflineAndBlockUnrestrictedBridgeAndSsrfRanges() throws Exception {
        ValidationResourceLimits defaults = ValidationResourceLimits.defaults(false);
        assertFalse(defaults.allowNetwork());

        EgressPolicyValidator defaultPolicy = new EgressPolicyValidator(false, "", "", "repo.maven.apache.org");
        assertEquals("none", defaultPolicy.resolveDockerNetworkMode(false));
        assertThrows(IllegalArgumentException.class, () -> defaultPolicy.resolveDockerNetworkMode(true));

        EgressPolicyValidator bridgePolicy = new EgressPolicyValidator(true, "bridge", "", "repo.maven.apache.org");
        assertThrows(IllegalArgumentException.class, () -> bridgePolicy.resolveDockerNetworkMode(true));

        EgressPolicyValidator hostPolicy = new EgressPolicyValidator(true, "host", "", "repo.maven.apache.org");
        assertThrows(IllegalArgumentException.class, () -> hostPolicy.resolveDockerNetworkMode(true));

        EgressPolicyValidator isolatedPolicy = new EgressPolicyValidator(
                true, "ug-isolated-egress", "http://egress-proxy:3128", "repo.maven.apache.org");
        assertEquals("ug-isolated-egress", isolatedPolicy.resolveDockerNetworkMode(true));

        // Block loopback, RFC1918, link-local, metadata, alternate representations, and non-allowlisted hosts.
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("127.0.0.1")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("10.0.0.1")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("172.16.5.4")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("192.168.1.1")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("169.254.169.254")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("100.64.0.1")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("0.0.0.0")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("::1")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("fe80::1")));
        assertTrue(isolatedPolicy.isBlockedAddress(InetAddress.getByName("fd00:ec2::254")));
        assertFalse(isolatedPolicy.isBlockedAddress(InetAddress.getByName("93.184.216.34")));

        assertThrows(IllegalArgumentException.class, () -> isolatedPolicy.validateDestinationUrl("http://169.254.169.254/latest/meta-data/"));
        assertThrows(IllegalArgumentException.class, () -> isolatedPolicy.validateDestinationUrl("http://localhost:8080/actuator"));
        assertThrows(IllegalArgumentException.class, () -> isolatedPolicy.validateDestinationUrl("http://2130706433/"));
        assertThrows(IllegalArgumentException.class, () -> isolatedPolicy.validateDestinationUrl("http://0177.0.0.1/"));
        assertThrows(IllegalArgumentException.class, () -> isolatedPolicy.validateDestinationUrl("https://evil.example.com/"));
        assertThrows(IllegalArgumentException.class, () -> isolatedPolicy.validateDestinationUrl("file:///etc/passwd"));
    }

    // -----------------------------------------------------------------------
    // UG-SEC-004: Resource Exhaustion Bounds
    // -----------------------------------------------------------------------
    @Test
    void ugSec004_shouldEnforceNumericResourceAndPayloadBounds() {
        ValidationQuotaGuard guard = new ValidationQuotaGuard();
        assertThrows(IllegalArgumentException.class, () -> guard.validateLimits(
                new ValidationResourceLimits("16.0", "512m", 128, 60, false)));
        assertThrows(IllegalArgumentException.class, () -> guard.validateLimits(
                new ValidationResourceLimits("0.1", "512m", 128, 60, false)));
        assertThrows(IllegalArgumentException.class, () -> guard.validateLimits(
                new ValidationResourceLimits("1.0", "16g", 128, 60, false)));
        assertThrows(IllegalArgumentException.class, () -> guard.validateLimits(
                new ValidationResourceLimits("1.0", "16m", 128, 60, false)));
        assertThrows(IllegalArgumentException.class, () -> guard.validateLimits(
                new ValidationResourceLimits("1.0", "512m", 4096, 60, false)));
        assertThrows(IllegalArgumentException.class, () -> guard.validateLimits(
                new ValidationResourceLimits("1.0", "512m", 128, 3600, false)));

        assertDoesNotThrow(() -> guard.validateLimits(
                new ValidationResourceLimits("1.5", "512m", 128, 120, false)));

        String hugePom = "x".repeat(3 * 1024 * 1024);
        ValidationRequest oversized = new ValidationRequest(
                null,
                List.of(new BuildFileInput("pom.xml", hugePom)),
                List.of(new UpgradeProposalInput("com.a", "b", "2.0.0", null, null, null, null)),
                null, null, null, null, null, null, true, null, 1,
                List.of(ValidationStage.COMPILE),
                null
        );
        assertThrows(IllegalArgumentException.class, () -> guard.validateRequest(oversized));
    }

    // -----------------------------------------------------------------------
    // UG-SEC-005: Bounded Rate Limiter & Trusted Proxy IP
    // -----------------------------------------------------------------------
    @Test
    void ugSec005_shouldBoundKeyCardinalityEvictExpiredAndFailClosedOnStoreOutage() {
        AuthRateLimiter limiter = new AuthRateLimiter(2, 60, 16, true, null);
        Instant t0 = Instant.parse("2027-01-01T00:00:00Z");

        limiter.checkAllowed("user:1", t0);
        limiter.checkAllowed("user:1", t0);
        assertThrows(RateLimitExceededException.class, () -> limiter.checkAllowed("user:1", t0));

        // Fill key capacity up to 16
        for (int i = 2; i <= 16; i++) {
            limiter.checkAllowed("user:" + i, t0);
        }
        assertEquals(16, limiter.trackedKeyCount());
        // 17th unique key rejected before unbounded growth
        assertThrows(RateLimitExceededException.class, () -> limiter.checkAllowed("user:17", t0));

        // After window expires, eviction removes expired entries independently of key reuse
        Instant t1 = t0.plusSeconds(61);
        assertEquals(16, limiter.evictExpired(t1));
        assertEquals(0, limiter.trackedKeyCount());
        assertDoesNotThrow(() -> limiter.checkAllowed("user:17", t1));

        // Fail-closed policy when distributed store errors
        AuthRateLimiter failingStoreLimiter = new AuthRateLimiter(5, 60, 100, true,
                (key, max, win, now) -> { throw new RuntimeException("redis down"); });
        assertThrows(RateLimitExceededException.class, () -> failingStoreLimiter.checkAllowed("login:ip:1.2.3.4", t0));

        // Trusted proxy IP extraction
        ClientIpResolver ipResolver = new ClientIpResolver("10.0.0.10");
        MockHttpServletRequest untrusted = new MockHttpServletRequest();
        untrusted.setRemoteAddr("203.0.113.5");
        untrusted.addHeader("X-Forwarded-For", "198.51.100.9");
        assertEquals("203.0.113.5", ipResolver.resolveClientIp(untrusted));

        MockHttpServletRequest trusted = new MockHttpServletRequest();
        trusted.setRemoteAddr("10.0.0.10");
        trusted.addHeader("X-Forwarded-For", "198.51.100.9, 10.0.0.10");
        assertEquals("198.51.100.9", ipResolver.resolveClientIp(trusted));
    }

    // -----------------------------------------------------------------------
    // UG-SEC-006: Refresh Cookie Secure Startup Guard & Strict CSRF Origin
    // -----------------------------------------------------------------------
    @Test
    void ugSec006_shouldFailProdStartupOnInsecureCookieAndRejectMissingOrUntrustedOrigin() {
        CorsConfig cors = new CorsConfig("http://localhost:5173");
        AuthService authService = new AuthService(
                mock(UserRepository.class),
                mock(RefreshTokenRepository.class),
                mock(AuditEventRepository.class),
                mock(PasswordEncoder.class),
                new JwtService(jsonMapper, SECRET_V1, 900),
                new AuthRateLimiter(10, 60),
                cors,
                604800,
                true
        );

        assertThrows(ForbiddenException.class, () -> authService.validateCsrfOrigin(null, null));
        assertThrows(ForbiddenException.class, () -> authService.validateCsrfOrigin("", ""));
        assertThrows(ForbiddenException.class, () -> authService.validateCsrfOrigin("not-a-uri", null));
        assertThrows(ForbiddenException.class, () -> authService.validateCsrfOrigin("https://evil.example", null));
        assertDoesNotThrow(() -> authService.validateCsrfOrigin("http://localhost:5173", null));
        assertDoesNotThrow(() -> authService.validateCsrfOrigin(null, "http://localhost:5173/dashboard"));

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        AuthController insecureProdController = new AuthController(
                authService, false, new ClientIpResolver(""), new AuthRateLimiter(10, 60), prodEnv);
        try {
            var m = AuthController.class.getDeclaredMethod("validateProductionCookieSecurity");
            m.setAccessible(true);
            var ex = assertThrows(java.lang.reflect.InvocationTargetException.class, () -> m.invoke(insecureProdController));
            assertInstanceOf(IllegalStateException.class, ex.getCause());
        } catch (NoSuchMethodException e) {
            fail("validateProductionCookieSecurity method missing");
        }
    }

    // -----------------------------------------------------------------------
    // UG-SEC-007: JWT Claim Validation & Key Rotation
    // -----------------------------------------------------------------------
    @Test
    void ugSec007_shouldValidateClaimsAndSupportKeyRotation() {
        UUID userId = UUID.randomUUID();
        JwtService v1 = new JwtService(jsonMapper, SECRET_V1, "v1", "", "upgradeguard", "upgradeguard-api", 300);
        String tokenFromV1 = v1.issueAccessToken(userId, "a@example.com", "USER");

        // Valid under v1
        JwtService.JwtClaims claims = v1.parseAndValidate(tokenFromV1);
        assertEquals(userId, claims.userId());

        // Issuer mismatch rejected
        JwtService wrongIssuer = new JwtService(jsonMapper, SECRET_V1, "v1", "", "other-issuer", "upgradeguard-api", 300);
        assertThrows(IllegalArgumentException.class, () -> wrongIssuer.parseAndValidate(tokenFromV1));

        // Audience mismatch rejected
        JwtService wrongAudience = new JwtService(jsonMapper, SECRET_V1, "v1", "", "upgradeguard", "other-api", 300);
        assertThrows(IllegalArgumentException.class, () -> wrongAudience.parseAndValidate(tokenFromV1));

        // Key rotation: v2 accepts token signed with retired v1 key via kid header
        JwtService v2 = new JwtService(jsonMapper, SECRET_V2, "v2", "v1=" + SECRET_V1, "upgradeguard", "upgradeguard-api", 300);
        assertEquals(userId, v2.parseAndValidate(tokenFromV1).userId());

        // Tampered token rejected
        String tampered = tokenFromV1.substring(0, tokenFromV1.length() - 2) + "XX";
        assertThrows(IllegalArgumentException.class, () -> v2.parseAndValidate(tampered));

        // alg=none rejected
        String noneHeader = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String[] parts = tokenFromV1.split("\\.");
        assertThrows(IllegalArgumentException.class, () -> v2.parseAndValidate(noneHeader + "." + parts[1] + "." + parts[2]));
    }

    // -----------------------------------------------------------------------
    // UG-SEC-008: JWT Immutable Subject Identity Binding
    // -----------------------------------------------------------------------
    @Test
    void ugSec008_shouldLoadByImmutableUserIdNotEmailAndRejectMismatchOrDeletedUser() throws Exception {
        SecurityContextHolder.clearContext();
        UUID userId = UUID.randomUUID();
        JwtService jwtService = new JwtService(jsonMapper, SECRET_V1, 300);
        String token = jwtService.issueAccessToken(userId, "old-email@example.com", "USER");

        UserRepository userRepo = mock(UserRepository.class);
        User activeUser = new User(userId, "new-email@example.com", "hash", "Renamed User");
        when(userRepo.findById(userId)).thenReturn(Optional.of(activeUser));

        CustomUserDetailsService uds = new CustomUserDetailsService(userRepo);
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, uds);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(req, res, chain);
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        AuthenticatedUser principal = (AuthenticatedUser) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertEquals(userId, principal.id());
        assertEquals("new-email@example.com", principal.email());
        verify(userRepo).findById(userId);
        verify(userRepo, never()).findByEmailIgnoreCase(anyString());

        // Deleted user clears context
        SecurityContextHolder.clearContext();
        when(userRepo.findById(userId)).thenReturn(Optional.empty());
        filter.doFilter(req, res, chain);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    // -----------------------------------------------------------------------
    // UG-SEC-009: Bounded GitHub Response Reader
    // -----------------------------------------------------------------------
    @Test
    void ugSec009_shouldRejectOversizedHttpResponseWithoutExhaustingMemory() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] largeBody = "A".repeat(20_000).getBytes(StandardCharsets.UTF_8);
        server.createContext("/big", exchange -> {
            exchange.sendResponseHeaders(200, largeBody.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(largeBody);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + port + "/big"))
                    .GET()
                    .build();
            HttpClient client = HttpClient.newHttpClient();
            assertThrows(IOException.class, () -> BoundedResponseReader.sendBounded(client, req, 1024, "test"));
            BoundedResponseReader.BoundedHttpResponse ok = BoundedResponseReader.sendBounded(client, req, 32_768, "test");
            assertEquals(20_000, ok.byteLength());
        } finally {
            server.stop(0);
        }
    }

    // -----------------------------------------------------------------------
    // UG-SEC-010: Hostile Build Isolation Command Options
    // -----------------------------------------------------------------------
    @Test
    void ugSec010_shouldEmitUlimitsAndOptionalSeccompAppArmorRuntime(@TempDir Path tempDir) {
        DockerValidationCommandBuilder builder = new DockerValidationCommandBuilder(
                new EgressPolicyValidator(false, "", "", ""),
                new ValidationQuotaGuard(),
                "/opt/ug/seccomp-maven.json",
                "ug-maven-profile",
                "runsc"
        );
        List<String> cmd = builder.buildCommand(
                "ug-val-sec", "21",
                tempDir.resolve("snap"), tempDir.resolve("work"), null,
                Set.of(), Set.of(), Map.of(),
                List.of(ValidationStage.COMPILE),
                ValidationResourceLimits.defaults(true)
        );
        assertTrue(cmd.contains("--runtime=runsc"));
        assertTrue(cmd.contains("--security-opt=seccomp=/opt/ug/seccomp-maven.json"));
        assertTrue(cmd.contains("--security-opt=apparmor=ug-maven-profile"));
        assertTrue(cmd.contains("core=0:0"));
        assertTrue(cmd.contains("nofile=1024:1024"));
        assertTrue(cmd.contains("nproc=256:256"));
    }

    // -----------------------------------------------------------------------
    // UG-SEC-011: Encryption Key Versioning & Rotation
    // -----------------------------------------------------------------------
    @Test
    void ugSec011_shouldSupportVersionedEncryptionLegacyDecryptAndRotation() throws Exception {
        TokenEncryptionService svc1 = new TokenEncryptionService(ENC_KEY_1, "k1", "");
        String v1Ciphertext = svc1.encrypt("sample-plaintext-value-one");
        assertTrue(v1Ciphertext.startsWith("v1:k1:"));
        assertEquals("sample-plaintext-value-one", svc1.decrypt(v1Ciphertext));
        assertFalse(svc1.needsRotation(v1Ciphertext));

        // Rotate active key to k2 while keeping k1 as previous key
        TokenEncryptionService svc2 = new TokenEncryptionService(ENC_KEY_2, "k2", "k1=" + ENC_KEY_1);
        assertTrue(svc2.needsRotation(v1Ciphertext));
        assertEquals("sample-plaintext-value-one", svc2.decrypt(v1Ciphertext));

        String v2Ciphertext = svc2.rotateToActiveKey(v1Ciphertext);
        assertTrue(v2Ciphertext.startsWith("v1:k2:"));
        assertFalse(svc2.needsRotation(v2Ciphertext));
        assertEquals("sample-plaintext-value-one", svc2.decrypt(v2Ciphertext));

        // Re-labeling keyId fails GCM AAD verification
        String relabeled = v1Ciphertext.replace("v1:k1:", "v1:k2:");
        assertThrows(IllegalStateException.class, () -> svc2.decrypt(relabeled));

        // Legacy unversioned Base64 ciphertext encrypted with k1 remains decryptable
        String legacy = encryptLegacyAesGcm(ENC_KEY_1, "sample-legacy-value-two");
        assertTrue(svc2.needsRotation(legacy));
        assertEquals("sample-legacy-value-two", svc2.decrypt(legacy));
    }

    private static String encryptLegacyAesGcm(String keyB64, String plaintext) throws Exception {
        byte[] keyBytes = Base64.getDecoder().decode(keyB64);
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, iv));
        byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        byte[] combined = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(ct, 0, combined, iv.length, ct.length);
        return Base64.getEncoder().encodeToString(combined);
    }
}
