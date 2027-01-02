
package com.upgradeguard.project.controller;

import com.upgradeguard.common.exception.UnauthorizedException;
import com.upgradeguard.project.dto.ProjectResponse;
import com.upgradeguard.project.service.ProjectService;
import com.upgradeguard.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @PostMapping
    public ResponseEntity<ProjectResponse> createProject(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody ProjectRequest request
    ) {
        ProjectResponse project = projectService.createProject(
                requireUserId(user),
                request.name(),
                request.description(),
                request.repositoryUrl()
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(project);
    }

    @GetMapping
    public ResponseEntity<List<ProjectResponse>> getAllProjects(
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return ResponseEntity.ok(projectService.getAllProjects(requireUserId(user)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProjectResponse> getProjectById(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id
    ) {
        return ResponseEntity.ok(projectService.getProjectById(requireUserId(user), id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ProjectResponse> updateProject(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id,
            @Valid @RequestBody ProjectRequest request
    ) {
        ProjectResponse updatedProject = projectService.updateProject(
                requireUserId(user),
                id,
                request.name(),
                request.description(),
                request.repositoryUrl()
        );

        return ResponseEntity.ok(updatedProject);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteProject(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id
    ) {
        projectService.deleteProject(requireUserId(user), id);
        return ResponseEntity.noContent().build();
    }

    private static UUID requireUserId(AuthenticatedUser user) {
        if (user == null || user.id() == null) {
            throw new UnauthorizedException("Authentication is required.");
        }
        return user.id();
    }

    public record ProjectRequest(

            @NotBlank(message = "Project name is required")
            @Size(max = 120, message = "Project name cannot exceed 120 characters")
            String name,

            String description,

            @Size(max = 2048, message = "Repository URL cannot exceed 2048 characters")
            String repositoryUrl

    ) {
    }

}
