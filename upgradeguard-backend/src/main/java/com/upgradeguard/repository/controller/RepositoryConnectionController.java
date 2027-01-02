package com.upgradeguard.repository.controller;

import com.upgradeguard.common.exception.UnauthorizedException;
import com.upgradeguard.repository.dto.RepositoryConnectionRequest;
import com.upgradeguard.repository.dto.RepositoryConnectionResponse;
import com.upgradeguard.repository.service.RepositoryConnectionService;
import com.upgradeguard.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/projects/{projectId}/repositories")
public class RepositoryConnectionController {

    private final RepositoryConnectionService repositoryConnectionService;

    public RepositoryConnectionController(
            RepositoryConnectionService repositoryConnectionService
    ) {
        this.repositoryConnectionService = repositoryConnectionService;
    }

    @PostMapping
    public ResponseEntity<RepositoryConnectionResponse> connectRepository(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID projectId,
            @Valid @RequestBody RepositoryConnectionRequest request
    ) {
        RepositoryConnectionResponse response =
                repositoryConnectionService.connectRepository(
                        requireUserId(user),
                        projectId,
                        request.repositoryUrl()
                );

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<RepositoryConnectionResponse>> getRepositories(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID projectId
    ) {
        return ResponseEntity.ok(
                repositoryConnectionService.getRepositoriesByProject(requireUserId(user), projectId)
        );
    }

    private static UUID requireUserId(AuthenticatedUser user) {
        if (user == null || user.id() == null) {
            throw new UnauthorizedException("Authentication is required.");
        }
        return user.id();
    }
}