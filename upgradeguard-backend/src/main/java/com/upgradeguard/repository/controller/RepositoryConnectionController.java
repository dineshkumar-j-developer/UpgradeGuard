package com.upgradeguard.repository.controller;

import com.upgradeguard.repository.dto.RepositoryConnectionRequest;
import com.upgradeguard.repository.dto.RepositoryConnectionResponse;
import com.upgradeguard.repository.service.RepositoryConnectionService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
            @PathVariable UUID projectId,
            @Valid @RequestBody RepositoryConnectionRequest request
    ) {
        RepositoryConnectionResponse response =
                repositoryConnectionService.connectRepository(
                        projectId,
                        request.repositoryUrl()
                );

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<RepositoryConnectionResponse>> getRepositories(
            @PathVariable UUID projectId
    ) {
        return ResponseEntity.ok(
                repositoryConnectionService.getRepositoriesByProject(projectId)
        );
    }
}