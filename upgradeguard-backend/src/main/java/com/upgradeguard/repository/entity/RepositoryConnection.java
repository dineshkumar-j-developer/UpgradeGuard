package com.upgradeguard.repository.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "repository_connections")
public class RepositoryConnection {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "repository_url", nullable = false, length = 2048)
    private String repositoryUrl;

    @Column(nullable = false, length = 30)
    private String provider;

    @Column(name = "installation_id")
    private UUID installationId;

    @Column(name = "grant_id")
    private UUID grantId;

    @Column(name = "provider_repository_id", length = 64)
    private String providerRepositoryId;

    @Column(name = "owner_login", length = 100)
    private String ownerLogin;

    @Column(name = "repository_name", length = 100)
    private String repositoryName;

    @Column(name = "default_branch", length = 255)
    private String defaultBranch;

    @Column(name = "connection_status", nullable = false, length = 30)
    private String connectionStatus = "ACTIVE";

    @Column(name = "connected_at", nullable = false)
    private Instant connectedAt;

    protected RepositoryConnection() {
    }

    public RepositoryConnection(
            UUID projectId,
            String repositoryUrl,
            String provider
    ) {
        this.projectId = projectId;
        this.repositoryUrl = repositoryUrl;
        this.provider = provider;
    }

    public RepositoryConnection(
            UUID projectId,
            String repositoryUrl,
            String provider,
            UUID installationId,
            UUID grantId,
            String providerRepositoryId,
            String ownerLogin,
            String repositoryName,
            String defaultBranch
    ) {
        this.projectId = projectId;
        this.repositoryUrl = repositoryUrl;
        this.provider = provider;
        this.installationId = installationId;
        this.grantId = grantId;
        this.providerRepositoryId = providerRepositoryId;
        this.ownerLogin = ownerLogin;
        this.repositoryName = repositoryName;
        this.defaultBranch = defaultBranch;
        this.connectionStatus = "ACTIVE";
    }

    @PrePersist
    protected void onCreate() {
        if (connectedAt == null) {
            connectedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getProjectId() {
        return projectId;
    }

    public String getRepositoryUrl() {
        return repositoryUrl;
    }

    public String getProvider() {
        return provider;
    }

    public UUID getInstallationId() {
        return installationId;
    }

    public UUID getGrantId() {
        return grantId;
    }

    public String getProviderRepositoryId() {
        return providerRepositoryId;
    }

    public String getOwnerLogin() {
        return ownerLogin;
    }

    public String getRepositoryName() {
        return repositoryName;
    }

    public String getDefaultBranch() {
        return defaultBranch;
    }

    public String getConnectionStatus() {
        return connectionStatus;
    }

    public Instant getConnectedAt() {
        return connectedAt;
    }

    public void setConnectionStatus(String connectionStatus) {
        this.connectionStatus = connectionStatus;
    }
}
