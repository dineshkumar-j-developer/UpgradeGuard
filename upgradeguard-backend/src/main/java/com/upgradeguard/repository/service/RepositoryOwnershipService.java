package com.upgradeguard.repository.service;

import com.upgradeguard.common.exception.BadRequestException;
import com.upgradeguard.common.exception.ConflictException;
import com.upgradeguard.common.exception.ForbiddenException;
import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.github.client.GitHubClient;
import com.upgradeguard.github.dto.GitHubRepositoryResponse;
import com.upgradeguard.github.entity.UserGitHubGrant;
import com.upgradeguard.github.repository.UserGitHubGrantRepository;
import com.upgradeguard.github.service.GitHubAuthService;
import com.upgradeguard.project.service.ProjectOwnershipService;
import com.upgradeguard.repository.entity.RepositoryConnection;
import com.upgradeguard.repository.repository.RepositoryConnectionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RepositoryOwnershipService {

    private final RepositoryConnectionRepository repositoryConnectionRepository;
    private final ProjectOwnershipService projectOwnershipService;
    private final UserGitHubGrantRepository grantRepository;
    private final GitHubAuthService gitHubAuthService;
    private final GitHubClient gitHubClient;

    public RepositoryOwnershipService(
            RepositoryConnectionRepository repositoryConnectionRepository,
            ProjectOwnershipService projectOwnershipService,
            UserGitHubGrantRepository grantRepository,
            GitHubAuthService gitHubAuthService,
            GitHubClient gitHubClient
    ) {
        this.repositoryConnectionRepository = repositoryConnectionRepository;
        this.projectOwnershipService = projectOwnershipService;
        this.grantRepository = grantRepository;
        this.gitHubAuthService = gitHubAuthService;
        this.gitHubClient = gitHubClient;
    }

    @Transactional
    public RepositoryV1Dto connectRepository(
            UUID ownerUserId,
            UUID projectId,
            String repositoryUrl,
            UUID grantId
    ) throws IOException, InterruptedException {
        projectOwnershipService.requireOwnedProject(ownerUserId, projectId);
        OwnerRepo ownerRepo = parseGitHubUrl(repositoryUrl);

        String token = null;
        UUID installationUuid = null;
        if (grantId != null) {
            UserGitHubGrant grant = grantRepository.findByIdAndUserId(grantId, ownerUserId)
                    .orElseThrow(() -> new ForbiddenException("GitHub grant not found or not owned by user."));
            installationUuid = grant.getInstallationId();
            token = gitHubAuthService.mintScopedRepositoryToken(ownerUserId, grantId, ownerRepo.repo());
        }

        GitHubRepositoryResponse repoMeta = gitHubClient.getRepositoryWithToken(
                ownerRepo.owner(),
                ownerRepo.repo(),
                token
        );

        String providerRepoId = repoMeta.id() != null
                ? String.valueOf(repoMeta.id())
                : ownerRepo.owner() + "/" + ownerRepo.repo();

        if (repositoryConnectionRepository.existsByProjectIdAndProviderAndProviderRepositoryId(
                projectId, "GITHUB", providerRepoId)) {
            throw new ConflictException("Repository is already connected to this project.");
        }

        RepositoryConnection saved = repositoryConnectionRepository.save(new RepositoryConnection(
                projectId,
                "https://github.com/" + ownerRepo.owner() + "/" + ownerRepo.repo(),
                "GITHUB",
                installationUuid,
                grantId,
                providerRepoId,
                ownerRepo.owner(),
                ownerRepo.repo(),
                repoMeta.defaultBranch()
        ));
        return toDto(saved);
    }

    public List<RepositoryV1Dto> listRepositories(UUID ownerUserId, UUID projectId) {
        projectOwnershipService.requireOwnedProject(ownerUserId, projectId);
        return repositoryConnectionRepository.findByProjectId(projectId).stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public void disconnectRepository(UUID ownerUserId, UUID repositoryId) {
        RepositoryConnection connection = repositoryConnectionRepository.findOwnedById(repositoryId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found: " + repositoryId));
        repositoryConnectionRepository.delete(connection);
    }

    public RepositoryConnection requireOwnedRepository(UUID ownerUserId, UUID repositoryId) {
        return repositoryConnectionRepository.findOwnedById(repositoryId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found: " + repositoryId));
    }

    private OwnerRepo parseGitHubUrl(String repositoryUrl) {
        try {
            URI uri = URI.create(repositoryUrl.trim());
            String path = uri.getPath();
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || !"github.com".equalsIgnoreCase(uri.getHost())
                    || path == null
                    || !path.matches("/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/?")
                    || uri.getQuery() != null
                    || uri.getFragment() != null) {
                throw new BadRequestException("Please provide a valid https://github.com/<owner>/<repo> URL.");
            }
            String trimmed = path.startsWith("/") ? path.substring(1) : path;
            if (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            String[] parts = trimmed.split("/");
            return new OwnerRepo(parts[0], parts[1]);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Please provide a valid https://github.com/<owner>/<repo> URL.");
        }
    }

    private RepositoryV1Dto toDto(RepositoryConnection c) {
        return new RepositoryV1Dto(
                c.getId(),
                c.getProjectId(),
                c.getProvider(),
                c.getProviderRepositoryId(),
                c.getOwnerLogin(),
                c.getRepositoryName(),
                c.getDefaultBranch(),
                c.getConnectionStatus(),
                c.getConnectedAt()
        );
    }

    private record OwnerRepo(String owner, String repo) {
    }

    public record RepositoryV1Dto(
            UUID id,
            UUID projectId,
            String provider,
            String providerRepositoryId,
            String ownerLogin,
            String repositoryName,
            String defaultBranch,
            String connectionStatus,
            Instant connectedAt
    ) {
    }
}
