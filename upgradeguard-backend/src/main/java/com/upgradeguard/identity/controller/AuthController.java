package com.upgradeguard.identity.controller;

import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.identity.dto.AuthDtos.*;
import com.upgradeguard.identity.service.AuthRateLimiter;
import com.upgradeguard.identity.service.AuthService;
import com.upgradeguard.identity.service.ClientIpResolver;
import com.upgradeguard.security.AuthenticatedUser;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;

@RestController
@RequestMapping("/api/v1")
public class AuthController {

    public static final String REFRESH_COOKIE_NAME = "ug_refresh";

    private final AuthService authService;
    private final boolean cookieSecure;
    private final ClientIpResolver clientIpResolver;
    private final AuthRateLimiter rateLimiter;
    private final Environment environment;

    public AuthController(
            AuthService authService,
            @Value("${upgradeguard.auth.cookie-secure:false}") boolean cookieSecure
    ) {
        this(authService, cookieSecure, new ClientIpResolver(""), null, null);
    }

    @Autowired
    public AuthController(
            AuthService authService,
            @Value("${upgradeguard.auth.cookie-secure:true}") boolean cookieSecure,
            ClientIpResolver clientIpResolver,
            AuthRateLimiter rateLimiter,
            Environment environment
    ) {
        this.authService = authService;
        this.cookieSecure = cookieSecure;
        this.clientIpResolver = clientIpResolver;
        this.rateLimiter = rateLimiter;
        this.environment = environment;
    }

    @PostConstruct
    void validateProductionCookieSecurity() {
        if (environment == null || cookieSecure) {
            return;
        }
        boolean isProd = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
        if (isProd) {
            throw new IllegalStateException(
                    "Refusing to start in production profile with insecure refresh cookies "
                            + "(upgradeguard.auth.cookie-secure / AUTH_COOKIE_SECURE must be true)."
            );
        }
    }

    @PostMapping("/auth/register")
    public ResponseEntity<ApiEnvelope<AuthResponse>> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientIp = clientIpResolver.resolveClientIp(httpRequest);
        IssuedSession session = authService.register(request, clientIp);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, buildRefreshCookie(session.rawRefreshToken(), session.refreshTtlSeconds()).toString())
                .body(ApiEnvelope.of(session.response()));
    }

    @PostMapping("/auth/login")
    public ResponseEntity<ApiEnvelope<AuthResponse>> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientIp = clientIpResolver.resolveClientIp(httpRequest);
        IssuedSession session = authService.login(request, clientIp);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, buildRefreshCookie(session.rawRefreshToken(), session.refreshTtlSeconds()).toString())
                .body(ApiEnvelope.of(session.response()));
    }

    @PostMapping("/auth/refresh")
    public ResponseEntity<ApiEnvelope<AuthResponse>> refresh(
            @CookieValue(name = REFRESH_COOKIE_NAME, required = false) String refreshToken,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
            @RequestHeader(value = HttpHeaders.REFERER, required = false) String referer,
            HttpServletRequest httpRequest
    ) {
        if (rateLimiter != null) {
            rateLimiter.checkAllowed("refresh:ip:" + clientIpResolver.resolveClientIp(httpRequest));
        }
        IssuedSession session = authService.refresh(refreshToken, origin, referer);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, buildRefreshCookie(session.rawRefreshToken(), session.refreshTtlSeconds()).toString())
                .body(ApiEnvelope.of(session.response()));
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout(
            @AuthenticationPrincipal AuthenticatedUser user,
            @CookieValue(name = REFRESH_COOKIE_NAME, required = false) String refreshToken,
            @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
            @RequestHeader(value = HttpHeaders.REFERER, required = false) String referer,
            HttpServletRequest httpRequest
    ) {
        if (rateLimiter != null) {
            rateLimiter.checkAllowed("logout:ip:" + clientIpResolver.resolveClientIp(httpRequest));
        }
        authService.logout(user == null ? null : user.id(), refreshToken, origin, referer);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, buildRefreshCookie("", 0).toString())
                .build();
    }

    @GetMapping("/users/me")
    public ResponseEntity<ApiEnvelope<UserDto>> me(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(ApiEnvelope.of(authService.getUserProfile(user.id())));
    }

    private ResponseCookie buildRefreshCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(REFRESH_COOKIE_NAME, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(maxAgeSeconds)
                .build();
    }
}
