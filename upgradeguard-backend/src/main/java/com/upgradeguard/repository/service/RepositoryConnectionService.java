package com.upgradeguard.repository.service;

import com.upgradeguard.common.exception.ProjectNotFoundException;
import com.upgradeguard.repository.dto.RepositoryConnectionResponse;
import com.upgradeguard.repository.entity.RepositoryConnection;
import com.upgradeguard.repository.repository.RepositoryConnectionRepository;
import com.upgradeguard.project.repository.ProjectRepository;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@Service
public class RepositoryConnectionService {

    private final RepositoryConnectionRepository repositoryConnectionRepository;
    private final ProjectRepository projectRepository;

    public RepositoryConnectionService(
            RepositoryConnectionRepository repositoryConnectionRepository,
            ProjectRepository projectRepository
    ) {
        this.repositoryConnectionRepository = repositoryConnectionRepository;
        this.projectRepository = projectRepository;
    }

    public RepositoryConnectionResponse connectRepository(
            UUID projectId,
            String repositoryUrl
    ) {
        if (!projectRepository.existsById(projectId)) {
            throw new ProjectNotFoundException(
                    "Project not found with ID: " + projectId
            );
        }

        validateGitHubUrl(repositoryUrl);

        RepositoryConnection connection = new RepositoryConnection(
                projectId,
                repositoryUrl,
                "GITHUB"
        );

        RepositoryConnection savedConnection =
                repositoryConnectionRepository.save(connection);

        return mapToResponse(savedConnection);
    }

    public List<RepositoryConnectionResponse> getRepositoriesByProject(
            UUID projectId
    ) {
        if (!projectRepository.existsById(projectId)) {
            throw new ProjectNotFoundException(
                    "Project not found with ID: " + projectId
            );
        }

        return repositoryConnectionRepository.findByProjectId(projectId)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    private void validateGitHubUrl(String repositoryUrl) {

        try {
            URI uri = URI.create(repositoryUrl);

            String path = uri.getPath();

            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || !"github.com".equalsIgnoreCase(uri.getHost())
                    || path == null
                    || !path.matches("/[^/]+/[^/]+/?")
                    || uri.getQuery() != null
                    || uri.getFragment() != null) {

                throw new IllegalArgumentException(
                        "Please provide a valid GitHub repository URL."
                );
            }

        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "Please provide a valid GitHub repository URL."
            );
        }
    }

    private RepositoryConnectionResponse mapToResponse(
            RepositoryConnection connection
    ) {
        return new RepositoryConnectionResponse(
                connection.getId(),
                connection.getProjectId(),
                connection.getRepositoryUrl(),
                connection.getProvider(),
                connection.getConnectedAt()
        );
    }
}