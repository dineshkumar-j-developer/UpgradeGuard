package com.upgradeguard.github.service;

import com.upgradeguard.common.exception.BadRequestException;
import com.upgradeguard.common.exception.ForbiddenException;
import com.upgradeguard.common.exception.UnauthorizedException;
import com.upgradeguard.github.client.GitHubClient;
import com.upgradeguard.github.entity.GitHubInstallation;
import com.upgradeguard.github.entity.GitHubOAuthState;
import com.upgradeguard.github.entity.UserGitHubGrant;
import com.upgradeguard.github.repository.GitHubInstallationRepository;
import com.upgradeguard.github.repository.GitHubOAuthStateRepository;
import com.upgradeguard.github.repository.UserGitHubGrantRepository;
import com.upgradeguard.identity.entity.AuditEvent;
import com.upgradeguard.identity.repository.AuditEventRepository;
import com.upgradeguard.identity.service.AuthService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class GitHubAuthService {

    private final GitHubClient gitHubClient;
    private final GitHubAppJwtService appJwtService;
    private final TokenEncryptionService encryptionService;
    private final GitHubInstallationRepository installationRepository;
    private final UserGitHubGrantRepository grantRepository;
    private final GitHubOAuthStateRepository stateRepository;
    private final AuditEventRepository auditEventRepository;
    private final String clientId;
    private final String clientSecret;
    private final String oauthBaseUrl;
    private final SecureRandom secureRandom = new SecureRandom();

    public GitHubAuthService(
            GitHubClient gitHubClient,
            GitHubAppJwtService appJwtService,
            TokenEncryptionService encryptionService,
            GitHubInstallationRepository installationRepository,
            UserGitHubGrantRepository grantRepository,
            GitHubOAuthStateRepository stateRepository,
            AuditEventRepository auditEventRepository,
            @Value("${upgradeguard.github.client-id:}") String clientId,
            @Value("${upgradeguard.github.client-secret:}") String clientSecret,
            @Value("${upgradeguard.github.oauth-base-url:https://github.com}") String oauthBaseUrl
    ) {
        this.gitHubClient = gitHubClient;
        this.appJwtService = appJwtService;
        this.encryptionService = encryptionService;
        this.installationRepository = installationRepository;
        this.grantRepository = grantRepository;
        this.stateRepository = stateRepository;
        this.auditEventRepository = auditEventRepository;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.oauthBaseUrl = oauthBaseUrl.endsWith("/") ? oauthBaseUrl.substring(0, oauthBaseUrl.length() - 1) : oauthBaseUrl;
    }

    @Transactional
    public String initiateAuthorization(UUID userId) {
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalStateException("GITHUB_CLIENT_ID must be configured.");
        }
        byte[] stateBytes = new byte[32];
        secureRandom.nextBytes(stateBytes);
        String rawState = Base64.getUrlEncoder().withoutPadding().encodeToString(stateBytes);
        stateRepository.save(new GitHubOAuthState(
                AuthService.sha256Hex(rawState),
                userId,
                Instant.now().plusSeconds(600)
        ));
        return oauthBaseUrl + "/login/oauth/authorize?client_id="
                + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&state=" + URLEncoder.encode(rawState, StandardCharsets.UTF_8);
    }

    @Transactional
    public GrantSummary handleCallback(UUID userId, String code, String rawState, Long requestedInstallationId)
            throws IOException, InterruptedException {
        if (code == null || code.isBlank() || rawState == null || rawState.isBlank()) {
            throw new BadRequestException("GitHub OAuth code and state are required.");
        }
        String stateHash = AuthService.sha256Hex(rawState);
        GitHubOAuthState state = stateRepository.findById(stateHash)
                .orElseThrow(() -> new BadRequestException("Invalid or expired OAuth state."));
        stateRepository.delete(state);

        if (!state.getUserId().equals(userId) || state.getExpiresAt().isBefore(Instant.now())) {
            throw new UnauthorizedException("OAuth state validation failed.");
        }

        GitHubClient.OAuthTokenPayload tokenPayload = gitHubClient.exchangeOAuthCode(clientId, clientSecret, code);
        if (tokenPayload.access_token() == null || tokenPayload.access_token().isBlank()) {
            throw new BadRequestException("GitHub OAuth exchange did not return an access token.");
        }

        GitHubClient.UserInstallationsPayload installations = gitHubClient.getUserInstallations(tokenPayload.access_token());
        List<GitHubClient.UserInstallationsPayload.InstallationItem> items =
                installations.installations() == null ? List.of() : installations.installations();
        if (items.isEmpty()) {
            throw new ForbiddenException("No GitHub App installations are authorized for this user.");
        }

        GitHubClient.UserInstallationsPayload.InstallationItem selected = requestedInstallationId == null
                ? items.get(0)
                : items.stream()
                        .filter(item -> item.id() == requestedInstallationId)
                        .findFirst()
                        .orElseThrow(() -> new ForbiddenException("User does not have access to installation " + requestedInstallationId));

        GitHubInstallation installation = installationRepository.findByGithubInstallationId(selected.id())
                .map(existing -> {
                    existing.updateAccount(selected.account().login(), selected.account().type());
                    existing.setStatus("ACTIVE");
                    return installationRepository.save(existing);
                })
                .orElseGet(() -> installationRepository.save(new GitHubInstallation(
                        selected.id(),
                        selected.account().login(),
                        selected.account().type()
                )));

        String encryptedAccess = encryptionService.encrypt(tokenPayload.access_token());
        String encryptedRefresh = encryptionService.encrypt(tokenPayload.refresh_token());
        Instant expiresAt = tokenPayload.expires_in() == null
                ? null
                : Instant.now().plusSeconds(tokenPayload.expires_in());

        UserGitHubGrant grant = grantRepository.findByUserIdAndInstallationId(userId, installation.getId())
                .map(existing -> {
                    existing.updateTokens(encryptedAccess, encryptedRefresh, expiresAt);
                    return grantRepository.save(existing);
                })
                .orElseGet(() -> grantRepository.save(new UserGitHubGrant(
                        userId,
                        installation.getId(),
                        encryptedAccess,
                        encryptedRefresh,
                        expiresAt
                )));

        auditEventRepository.save(new AuditEvent(
                userId,
                "GITHUB_GRANT_LINKED",
                "GITHUB_INSTALLATION",
                installation.getId().toString(),
                Map.of("githubInstallationId", installation.getGithubInstallationId())
        ));

        return new GrantSummary(
                grant.getId(),
                installation.getGithubInstallationId(),
                installation.getAccountLogin(),
                grant.getStatus(),
                grant.getCreatedAt()
        );
    }

    public List<GrantSummary> listUserInstallations(UUID userId) {
        return grantRepository.findByUserId(userId).stream()
                .map(grant -> {
                    GitHubInstallation inst = installationRepository.findById(grant.getInstallationId()).orElse(null);
                    return new GrantSummary(
                            grant.getId(),
                            inst == null ? null : inst.getGithubInstallationId(),
                            inst == null ? "unknown" : inst.getAccountLogin(),
                            grant.getStatus(),
                            grant.getCreatedAt()
                    );
                })
                .toList();
    }

    public String mintScopedRepositoryToken(UUID userId, UUID grantId, String repositoryName)
            throws IOException, InterruptedException {
        UserGitHubGrant grant = grantRepository.findByIdAndUserId(grantId, userId)
                .orElseThrow(() -> new ForbiddenException("GitHub grant not found or not owned by user."));
        if (!"ACTIVE".equals(grant.getStatus())) {
            throw new ForbiddenException("GitHub grant is not active: " + grant.getStatus());
        }
        GitHubInstallation installation = installationRepository.findById(grant.getInstallationId())
                .orElseThrow(() -> new ForbiddenException("GitHub installation not found."));
        if (!"ACTIVE".equals(installation.getStatus())) {
            throw new ForbiddenException("GitHub installation is not active: " + installation.getStatus());
        }
        String appJwt = appJwtService.createAppJwt();
        GitHubClient.InstallationTokenPayload tokenPayload = gitHubClient.createScopedInstallationToken(
                appJwt,
                installation.getGithubInstallationId(),
                repositoryName
        );
        return tokenPayload.token();
    }

    public record GrantSummary(
            UUID grantId,
            Long githubInstallationId,
            String githubAccountLogin,
            String status,
            Instant connectedAt
    ) {
    }
}
