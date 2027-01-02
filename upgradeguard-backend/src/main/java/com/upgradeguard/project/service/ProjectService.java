
package com.upgradeguard.project.service;

import com.upgradeguard.common.exception.ProjectNotFoundException;
import com.upgradeguard.project.dto.ProjectResponse;
import com.upgradeguard.project.entity.Project;
import com.upgradeguard.project.repository.ProjectRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class ProjectService {

    private final ProjectRepository projectRepository;

    public ProjectService(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    @Transactional
    public ProjectResponse createProject(
            UUID ownerUserId,
            String name,
            String description,
            String repositoryUrl
    ) {
        Objects.requireNonNull(ownerUserId, "ownerUserId is required");
        Project project = new Project(ownerUserId, name, description, repositoryUrl);

        Project savedProject = projectRepository.save(project);

        return mapToResponse(savedProject);
    }

    @Transactional(readOnly = true)
    public List<ProjectResponse> getAllProjects(UUID ownerUserId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId is required");
        return projectRepository.findByOwnerUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(ownerUserId)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProjectResponse getProjectById(UUID ownerUserId, UUID id) {
        Project project = requireOwnedProject(ownerUserId, id);
        return mapToResponse(project);
    }

    @Transactional
    public void deleteProject(UUID ownerUserId, UUID id) {
        Project project = requireOwnedProject(ownerUserId, id);
        project.markDeleted(Instant.now());
        projectRepository.save(project);
    }

    @Transactional
    public ProjectResponse updateProject(
            UUID ownerUserId,
            UUID id,
            String name,
            String description,
            String repositoryUrl
    ) {
        Project project = requireOwnedProject(ownerUserId, id);

        project.setName(name);
        project.setDescription(description);
        project.setRepositoryUrl(repositoryUrl);

        Project updatedProject = projectRepository.save(project);

        return mapToResponse(updatedProject);
    }

    private Project requireOwnedProject(UUID ownerUserId, UUID id) {
        Objects.requireNonNull(ownerUserId, "ownerUserId is required");
        return projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(id, ownerUserId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found: " + id));
    }

    private ProjectResponse mapToResponse(Project project) {
        return new ProjectResponse(
                project.getId(),
                project.getName(),
                project.getDescription(),
                project.getRepositoryUrl(),
                project.getCreatedAt(),
                project.getUpdatedAt()
        );
    }
}
