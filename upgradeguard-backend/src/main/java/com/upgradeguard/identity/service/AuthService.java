package com.upgradeguard.identity.service;

import com.upgradeguard.common.exception.ConflictException;
import com.upgradeguard.common.exception.ForbiddenException;
import com.upgradeguard.common.exception.UnauthorizedException;
import com.upgradeguard.config.CorsConfig;
import com.upgradeguard.identity.dto.AuthDtos.*;
import com.upgradeguard.identity.entity.AuditEvent;
import com.upgradeguard.identity.entity.RefreshToken;
import com.upgradeguard.identity.entity.User;
import com.upgradeguard.identity.repository.AuditEventRepository;
import com.upgradeguard.identity.repository.RefreshTokenRepository;
import com.upgradeguard.identity.repository.UserRepository;
import com.upgradeguard.security.JwtService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AuditEventRepository auditEventRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthRateLimiter rateLimiter;
    private final CorsConfig corsConfig;
    private final long refreshTokenTtlSeconds;
    private final boolean csrfRequireOrigin;
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            AuditEventRepository auditEventRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuthRateLimiter rateLimiter,
            CorsConfig corsConfig,
            @Value("${upgradeguard.auth.refresh-token-ttl-seconds:604800}") long refreshTokenTtlSeconds
    ) {
        this(userRepository, refreshTokenRepository, auditEventRepository, passwordEncoder,
                jwtService, rateLimiter, corsConfig, refreshTokenTtlSeconds, true);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            AuditEventRepository auditEventRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuthRateLimiter rateLimiter,
            CorsConfig corsConfig,
            @Value("${upgradeguard.auth.refresh-token-ttl-seconds:604800}") long refreshTokenTtlSeconds,
            @Value("${upgradeguard.auth.csrf-require-origin:true}") boolean csrfRequireOrigin
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.auditEventRepository = auditEventRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.rateLimiter = rateLimiter;
        this.corsConfig = corsConfig;
        this.refreshTokenTtlSeconds = refreshTokenTtlSeconds;
        this.csrfRequireOrigin = csrfRequireOrigin;
    }

    @Transactional
    public IssuedSession register(RegisterRequest request, String clientIp) {
        String email = normalizeEmail(request.email());
        rateLimiter.checkAllowed("reg:" + clientIp);

        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ConflictException("An account with this email already exists.");
        }

        User user = new User(
                UUID.randomUUID(),
                email,
                passwordEncoder.encode(request.password()),
                request.displayName().trim()
        );
        userRepository.save(user);
        auditEventRepository.save(new AuditEvent(
                user.getId(),
                "USER_REGISTERED",
                "USER",
                user.getId().toString(),
                Map.of()
        ));
        return issueNewSession(user, UUID.randomUUID());
    }

    @Transactional
    public IssuedSession login(LoginRequest request, String clientIp) {
        String email = normalizeEmail(request.email());
        rateLimiter.checkAllowed("login:ip:" + clientIp);
        rateLimiter.checkAllowed("login:email:" + email);

        User user = userRepository.findByEmailIgnoreCase(email).orElse(null);
        if (user == null || !"ACTIVE".equals(user.getStatus())
                || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            auditEventRepository.save(new AuditEvent(
                    user == null ? null : user.getId(),
                    "LOGIN_FAILED",
                    "USER",
                    user == null ? null : user.getId().toString(),
                    Map.of("reason", "invalid_credentials")
            ));
            throw new UnauthorizedException("Invalid email or password.");
        }

        auditEventRepository.save(new AuditEvent(
                user.getId(),
                "LOGIN_SUCCEEDED",
                "USER",
                user.getId().toString(),
                Map.of()
        ));
        return issueNewSession(user, UUID.randomUUID());
    }

    @Transactional(noRollbackFor = UnauthorizedException.class)
    public IssuedSession refresh(String rawRefreshToken, String originHeader, String refererHeader) {
        validateCsrfOrigin(originHeader, refererHeader);
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new UnauthorizedException("Refresh token is missing.");
        }

        String tokenHash = sha256Hex(rawRefreshToken);
        RefreshToken existing = refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token."));

        Instant now = Instant.now();
        if (existing.getRevokedAt() != null) {
            refreshTokenRepository.revokeFamily(existing.getTokenFamilyId(), now);
            auditEventRepository.save(new AuditEvent(
                    existing.getUserId(),
                    "REFRESH_TOKEN_REUSE_DETECTED",
                    "REFRESH_TOKEN_FAMILY",
                    existing.getTokenFamilyId().toString(),
                    Map.of("revokedTokenId", existing.getId().toString())
            ));
            throw new UnauthorizedException("Refresh token reuse detected. Session revoked.");
        }

        if (existing.getExpiresAt().isBefore(now)) {
            existing.revoke(now);
            refreshTokenRepository.save(existing);
            throw new UnauthorizedException("Refresh token expired.");
        }

        User user = userRepository.findById(existing.getUserId())
                .filter(u -> "ACTIVE".equals(u.getStatus()))
                .orElseThrow(() -> new UnauthorizedException("User account is inactive."));

        IssuedSession rotated = issueNewSession(user, existing.getTokenFamilyId());
        RefreshToken replacement = refreshTokenRepository.findByTokenHash(sha256Hex(rotated.rawRefreshToken()))
                .orElseThrow();
        existing.markRotated(replacement.getId(), now);
        refreshTokenRepository.save(existing);
        return rotated;
    }

    @Transactional
    public void logout(UUID userId, String rawRefreshToken, String originHeader, String refererHeader) {
        validateCsrfOrigin(originHeader, refererHeader);
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            refreshTokenRepository.findByTokenHash(sha256Hex(rawRefreshToken)).ifPresent(token -> {
                refreshTokenRepository.revokeFamily(token.getTokenFamilyId(), Instant.now());
            });
        }
        auditEventRepository.save(new AuditEvent(
                userId,
                "LOGOUT",
                "USER",
                userId == null ? null : userId.toString(),
                Map.of()
        ));
    }

    public UserDto getUserProfile(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("Authenticated user not found."));
        return toUserDto(user);
    }

    public void validateCsrfOrigin(String originHeader, String refererHeader) {
        String candidate = (originHeader != null && !originHeader.isBlank()) ? originHeader : refererHeader;
        if (candidate == null || candidate.isBlank()) {
            if (csrfRequireOrigin) {
                throw new ForbiddenException("Origin or Referer header is required for cookie-authenticated requests.");
            }
            return;
        }
        String normalizedOrigin = extractOrigin(candidate.trim());
        if (!corsConfig.getAllowedOrigins().contains(normalizedOrigin)) {
            throw new ForbiddenException("Cross-origin request rejected.");
        }
    }

    private IssuedSession issueNewSession(User user, UUID familyId) {
        byte[] randomBytes = new byte[32];
        secureRandom.nextBytes(randomBytes);
        String rawRefreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String tokenHash = sha256Hex(rawRefreshToken);

        RefreshToken refreshToken = new RefreshToken(
                UUID.randomUUID(),
                user.getId(),
                familyId,
                tokenHash,
                Instant.now().plusSeconds(refreshTokenTtlSeconds)
        );
        refreshTokenRepository.save(refreshToken);

        String accessToken = jwtService.issueAccessToken(user.getId(), user.getEmail(), user.getRole());
        AuthResponse response = new AuthResponse(
                accessToken,
                "Bearer",
                jwtService.getAccessTokenTtlSeconds(),
                toUserDto(user)
        );
        return new IssuedSession(response, rawRefreshToken, refreshTokenTtlSeconds);
    }

    private UserDto toUserDto(User user) {
        return new UserDto(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getStatus(),
                user.getCreatedAt()
        );
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase();
    }

    private String extractOrigin(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || host.isBlank()
                    || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                throw new ForbiddenException("Invalid request origin.");
            }
            int port = uri.getPort();
            return scheme.toLowerCase(java.util.Locale.ROOT)
                    + "://"
                    + host.toLowerCase(java.util.Locale.ROOT)
                    + (port > 0 ? ":" + port : "");
        } catch (IllegalArgumentException ex) {
            throw new ForbiddenException("Invalid request origin.");
        }
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
