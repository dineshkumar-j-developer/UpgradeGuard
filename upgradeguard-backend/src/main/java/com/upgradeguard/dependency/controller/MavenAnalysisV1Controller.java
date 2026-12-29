package com.upgradeguard.dependency.controller;

import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.dependency.persistence.MavenSnapshotService;
import com.upgradeguard.dependency.persistence.MavenSnapshotService.RepositoryDiscoveryV1Dto;
import com.upgradeguard.dependency.persistence.MavenSnapshotService.SnapshotDetailDto;
import com.upgradeguard.dependency.persistence.MavenSnapshotService.SnapshotSummaryDto;
import com.upgradeguard.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/repositories/{repositoryId}")
public class MavenAnalysisV1Controller {

    private final MavenSnapshotService snapshotService;

    public MavenAnalysisV1Controller(MavenSnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    @GetMapping("/discovery")
    public ResponseEntity<ApiEnvelope<RepositoryDiscoveryV1Dto>> discover(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID repositoryId
    ) throws IOException, InterruptedException {
        return ResponseEntity.ok(ApiEnvelope.of(snapshotService.discoverRepository(user.id(), repositoryId)));
    }

    @PostMapping("/analyses")
    public ResponseEntity<ApiEnvelope<SnapshotDetailDto>> runAnalysis(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID repositoryId,
            @RequestBody(required = false) RunAnalysisRequest request
    ) throws IOException, InterruptedException {
        String commitSha = request == null ? null : request.commitSha();
        SnapshotDetailDto detail = snapshotService.analyzeAndPersist(user.id(), repositoryId, commitSha, null);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.of(detail));
    }

    @GetMapping("/analyses")
    public ResponseEntity<ApiEnvelope<List<SnapshotSummaryDto>>> listAnalyses(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID repositoryId
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(snapshotService.listSnapshots(user.id(), repositoryId)));
    }

    @GetMapping("/analyses/{snapshotId}")
    public ResponseEntity<ApiEnvelope<SnapshotDetailDto>> getAnalysis(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID repositoryId,
            @PathVariable UUID snapshotId
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(snapshotService.getSnapshot(user.id(), repositoryId, snapshotId)));
    }

    public record RunAnalysisRequest(String commitSha) {
    }
}
