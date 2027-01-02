package com.upgradeguard.github.controller;

import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.github.service.GitHubAuthService;
import com.upgradeguard.github.service.GitHubAuthService.GrantSummary;
import com.upgradeguard.identity.service.AuthRateLimiter;
import com.upgradeguard.identity.service.ClientIpResolver;
import com.upgradeguard.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/github")
public class GitHubAuthController {

    private final GitHubAuthService gitHubAuthService;
    private final AuthRateLimiter rateLimiter;
    private final ClientIpResolver clientIpResolver;

    public GitHubAuthController(GitHubAuthService gitHubAuthService) {
        this(gitHubAuthService, null, null);
    }

    @Autowired
    public GitHubAuthController(
            GitHubAuthService gitHubAuthService,
            AuthRateLimiter rateLimiter,
            ClientIpResolver clientIpResolver
    ) {
        this.gitHubAuthService = gitHubAuthService;
        this.rateLimiter = rateLimiter;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping("/authorize")
    public ResponseEntity<ApiEnvelope<Map<String, String>>> authorize(
            @AuthenticationPrincipal AuthenticatedUser user,
            HttpServletRequest request
    ) {
        if (rateLimiter != null) {
            rateLimiter.checkAllowed("oauth:init:user:" + user.id());
            if (clientIpResolver != null) {
                rateLimiter.checkAllowed("oauth:init:ip:" + clientIpResolver.resolveClientIp(request));
            }
        }
        String url = gitHubAuthService.initiateAuthorization(user.id());
        return ResponseEntity.ok(ApiEnvelope.of(Map.of("authorizationUrl", url)));
    }

    @GetMapping("/callback")
    public ResponseEntity<ApiEnvelope<GrantSummary>> callback(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam String code,
            @RequestParam String state,
            @RequestParam(name = "installation_id", required = false) Long installationId,
            HttpServletRequest request
    ) throws IOException, InterruptedException {
        if (rateLimiter != null) {
            rateLimiter.checkAllowed("oauth:cb:user:" + user.id());
            if (clientIpResolver != null) {
                rateLimiter.checkAllowed("oauth:cb:ip:" + clientIpResolver.resolveClientIp(request));
            }
        }
        GrantSummary summary = gitHubAuthService.handleCallback(user.id(), code, state, installationId);
        return ResponseEntity.ok(ApiEnvelope.of(summary));
    }

    @GetMapping("/installations")
    public ResponseEntity<ApiEnvelope<List<GrantSummary>>> listInstallations(
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(gitHubAuthService.listUserInstallations(user.id())));
    }
}
