
package com.upgradeguard.project.controller;

import com.upgradeguard.project.dto.ProjectRequest;
import com.upgradeguard.project.service.ProjectService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.upgradeguard.project.dto.ProjectResponse;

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
    public ResponseEntity<ProjectResponse> createProject(@Valid @RequestBody ProjectRequest request) {

        ProjectResponse project = projectService.createProject(
                request.name(),
                request.description(),
                request.repositoryUrl()
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(project);
    }

    @GetMapping
    public ResponseEntity<List<ProjectResponse>> getAllProjects() {
        return ResponseEntity.ok(projectService.getAllProjects());
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProjectResponse> getProjectById(@PathVariable UUID id) {
        return ResponseEntity.ok(projectService.getProjectById(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ProjectResponse> updateProject(
            @PathVariable UUID id,
            @Valid @RequestBody ProjectRequest request
    ) {
        ProjectResponse updatedProject = projectService.updateProject(
                id,
                request.name(),
                request.description(),
                request.repositoryUrl()
        );

        return ResponseEntity.ok(updatedProject);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteProject(@PathVariable UUID id) {
        projectService.deleteProject(id);
        return ResponseEntity.noContent().build();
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
