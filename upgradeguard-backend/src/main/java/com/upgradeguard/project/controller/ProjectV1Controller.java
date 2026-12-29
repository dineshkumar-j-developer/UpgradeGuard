package com.upgradeguard.project.controller;

import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.common.response.ApiEnvelope.PaginationMeta;
import com.upgradeguard.project.service.ProjectOwnershipService;
import com.upgradeguard.project.service.ProjectOwnershipService.ProjectV1Dto;
import com.upgradeguard.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects")
public class ProjectV1Controller {

    private final ProjectOwnershipService projectService;

    public ProjectV1Controller(ProjectOwnershipService projectService) {
        this.projectService = projectService;
    }

    @GetMapping
    public ResponseEntity<ApiEnvelope<List<ProjectV1Dto>>> listProjects(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        Page<ProjectV1Dto> result = projectService.listProjects(user.id(), page, size);
        return ResponseEntity.ok(ApiEnvelope.of(
                result.getContent(),
                new PaginationMeta(result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages())
        ));
    }

    @PostMapping
    public ResponseEntity<ApiEnvelope<ProjectV1Dto>> createProject(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateProjectRequest request
    ) {
        ProjectV1Dto created = projectService.createProject(user.id(), request.name(), request.description());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiEnvelope.of(created));
    }

    @GetMapping("/{projectId}")
    public ResponseEntity<ApiEnvelope<ProjectV1Dto>> getProject(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID projectId
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(projectService.getProject(user.id(), projectId)));
    }

    @PatchMapping("/{projectId}")
    public ResponseEntity<ApiEnvelope<ProjectV1Dto>> updateProject(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID projectId,
            @Valid @RequestBody UpdateProjectRequest request
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(
                projectService.updateProject(user.id(), projectId, request.name(), request.description())
        ));
    }

    @DeleteMapping("/{projectId}")
    public ResponseEntity<Void> deleteProject(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID projectId
    ) {
        projectService.deleteProject(user.id(), projectId);
        return ResponseEntity.noContent().build();
    }

    public record CreateProjectRequest(
            @NotBlank(message = "Project name is required")
            @Size(max = 120, message = "Project name cannot exceed 120 characters")
            String name,
            String description
    ) {
    }

    public record UpdateProjectRequest(
            @Size(max = 120, message = "Project name cannot exceed 120 characters")
            String name,
            String description
    ) {
    }
}
