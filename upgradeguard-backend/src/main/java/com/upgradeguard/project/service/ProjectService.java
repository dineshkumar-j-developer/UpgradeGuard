
package com.upgradeguard.project.service;
import com.upgradeguard.project.dto.ProjectResponse;
import com.upgradeguard.common.exception.ProjectNotFoundException;
import com.upgradeguard.project.entity.Project;
import com.upgradeguard.project.repository.ProjectRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class ProjectService {

    private final ProjectRepository projectRepository;

    public ProjectService(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    public ProjectResponse createProject(
            String name,
            String description,
            String repositoryUrl
    ) {
        Project project = new Project(name, description, repositoryUrl);

        Project savedProject = projectRepository.save(project);

        return mapToResponse(savedProject);
    }

    public List<ProjectResponse> getAllProjects() {
        return projectRepository.findAll()
                .stream()
                .map(this::mapToResponse)
                .toList();
    }


    public ProjectResponse getProjectById(UUID id) {
        Project project = projectRepository.findById(id)
                .orElseThrow(() -> new ProjectNotFoundException(
                        "Project not found with ID: " + id
                ));

        return mapToResponse(project);
    }


    public void deleteProject(UUID id) {
        Project project = projectRepository.findById(id)
                .orElseThrow(() -> new ProjectNotFoundException(
                        "Project not found with ID: " + id
                ));

        projectRepository.delete(project);
    }

    public ProjectResponse updateProject(
            UUID id,
            String name,
            String description,
            String repositoryUrl
    ) {
        Project project = projectRepository.findById(id)
                .orElseThrow(() -> new ProjectNotFoundException(
                        "Project not found with ID: " + id
                ));

        project.setName(name);
        project.setDescription(description);
        project.setRepositoryUrl(repositoryUrl);

        Project updatedProject = projectRepository.save(project);

        return mapToResponse(updatedProject);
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
