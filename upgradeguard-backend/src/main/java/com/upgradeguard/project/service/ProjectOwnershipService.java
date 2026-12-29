package com.upgradeguard.project.service;

import com.upgradeguard.common.exception.ProjectNotFoundException;
import com.upgradeguard.project.entity.Project;
import com.upgradeguard.project.repository.ProjectRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class ProjectOwnershipService {

    private final ProjectRepository projectRepository;

    public ProjectOwnershipService(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    @Transactional
    public ProjectV1Dto createProject(UUID ownerUserId, String name, String description) {
        Project project = new Project(ownerUserId, name.trim(), description);
        return toDto(projectRepository.save(project));
    }

    public Page<ProjectV1Dto> listProjects(UUID ownerUserId, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 200);
        int safePage = Math.max(page, 0);
        return projectRepository.findByOwnerUserIdAndDeletedAtIsNull(
                ownerUserId,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"))
        ).map(this::toDto);
    }

    public ProjectV1Dto getProject(UUID ownerUserId, UUID projectId) {
        Project project = requireOwnedProject(ownerUserId, projectId);
        return toDto(project);
    }

    @Transactional
    public ProjectV1Dto updateProject(UUID ownerUserId, UUID projectId, String name, String description) {
        Project project = requireOwnedProject(ownerUserId, projectId);
        if (name != null && !name.isBlank()) {
            project.setName(name.trim());
        }
        if (description != null) {
            project.setDescription(description);
        }
        return toDto(projectRepository.save(project));
    }

    @Transactional
    public void deleteProject(UUID ownerUserId, UUID projectId) {
        Project project = requireOwnedProject(ownerUserId, projectId);
        project.markDeleted(Instant.now());
        projectRepository.save(project);
    }

    public Project requireOwnedProject(UUID ownerUserId, UUID projectId) {
        return projectRepository.findByIdAndOwnerUserIdAndDeletedAtIsNull(projectId, ownerUserId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found: " + projectId));
    }

    private ProjectV1Dto toDto(Project project) {
        return new ProjectV1Dto(
                project.getId(),
                project.getName(),
                project.getDescription(),
                project.getCreatedAt(),
                project.getUpdatedAt()
        );
    }

    public record ProjectV1Dto(
            UUID id,
            String name,
            String description,
            Instant createdAt,
            Instant updatedAt
    ) {
    }
}
