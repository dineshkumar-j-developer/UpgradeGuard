package com.upgradeguard.upgrade.controller;

import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.security.AuthenticatedUser;
import com.upgradeguard.upgrade.service.UpgradeCandidateDiscoveryService;
import com.upgradeguard.upgrade.service.UpgradeCandidateDiscoveryService.UpgradeCandidatesResponseDto;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/analyses/{analysisId}/upgrade-candidates")
public class UpgradeCandidateV1Controller {

    private final UpgradeCandidateDiscoveryService discoveryService;

    public UpgradeCandidateV1Controller(UpgradeCandidateDiscoveryService discoveryService) {
        this.discoveryService = discoveryService;
    }

    @GetMapping
    public ResponseEntity<ApiEnvelope<UpgradeCandidatesResponseDto>> getUpgradeCandidates(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID analysisId
    ) {
        UpgradeCandidatesResponseDto result = discoveryService.getCandidates(user.id(), analysisId);
        return ResponseEntity.ok(ApiEnvelope.of(result));
    }

    @PostMapping("/discover")
    public ResponseEntity<ApiEnvelope<UpgradeCandidatesResponseDto>> discoverUpgradeCandidates(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID analysisId
    ) {
        UpgradeCandidatesResponseDto result = discoveryService.discoverAndPersist(user.id(), analysisId);
        return ResponseEntity.ok(ApiEnvelope.of(result));
    }
}
