package com.upgradeguard.github.controller;

import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.github.service.GitHubAuthService;
import com.upgradeguard.github.service.GitHubAuthService.GrantSummary;
import com.upgradeguard.security.AuthenticatedUser;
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

    public GitHubAuthController(GitHubAuthService gitHubAuthService) {
        this.gitHubAuthService = gitHubAuthService;
    }

    @GetMapping("/authorize")
    public ResponseEntity<ApiEnvelope<Map<String, String>>> authorize(
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        String url = gitHubAuthService.initiateAuthorization(user.id());
        return ResponseEntity.ok(ApiEnvelope.of(Map.of("authorizationUrl", url)));
    }

    @GetMapping("/callback")
    public ResponseEntity<ApiEnvelope<GrantSummary>> callback(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam String code,
            @RequestParam String state,
            @RequestParam(name = "installation_id", required = false) Long installationId
    ) throws IOException, InterruptedException {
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
