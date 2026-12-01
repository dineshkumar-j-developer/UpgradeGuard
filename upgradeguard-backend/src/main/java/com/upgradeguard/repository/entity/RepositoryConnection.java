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

    @Column(nullable = false)
    private UUID projectId;

    @Column(nullable = false, length = 2048)
    private String repositoryUrl;

    @Column(nullable = false, length = 30)
    private String provider;

    @Column(nullable = false)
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

    @PrePersist
    protected void onCreate() {
        connectedAt = Instant.now();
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

    public Instant getConnectedAt() {
        return connectedAt;
    }
}