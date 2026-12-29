package com.upgradeguard.repository.controller;

import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.repository.service.RepositoryOwnershipService;
import com.upgradeguard.repository.service.RepositoryOwnershipService.RepositoryV1Dto;
import com.upgradeguard.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class RepositoryV1Controller {

    private final RepositoryOwnershipService repositoryService;

    public RepositoryV1Controller(RepositoryOwnershipService repositoryService) {
        this.repositoryService = repositoryService;
    }

    @GetMapping("/projects/{projectId}/repositories")
    public ResponseEntity<ApiEnvelope<List<RepositoryV1Dto>>> listRepositories(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID projectId
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(repositoryService.listRepositories(user.id(), projectId)));
    }

    @PostMapping("/projects/{projectId}/repositories")
    public ResponseEntity<ApiEnvelope<RepositoryV1Dto>> connectRepository(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID projectId,
            @Valid @RequestBody ConnectRepositoryRequest request
    ) throws IOException, InterruptedException {
        RepositoryV1Dto created = repositoryService.connectRepository(
                user.id(),
                projectId,
                request.repositoryUrl(),
                request.grantId()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.of(created));
    }

    @DeleteMapping("/repositories/{repositoryId}")
    public ResponseEntity<Void> disconnectRepository(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID repositoryId
    ) {
        repositoryService.disconnectRepository(user.id(), repositoryId);
        return ResponseEntity.noContent().build();
    }

    public record ConnectRepositoryRequest(
            @NotBlank(message = "Repository URL is required")
            String repositoryUrl,
            UUID grantId
    ) {
    }
}
