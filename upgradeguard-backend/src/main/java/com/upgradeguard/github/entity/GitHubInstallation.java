package com.upgradeguard.github.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "github_installations")
public class GitHubInstallation {

    @Id
    private UUID id;

    @Column(name = "github_installation_id", nullable = false, unique = true)
    private long githubInstallationId;

    @Column(name = "account_login", nullable = false, length = 100)
    private String accountLogin;

    @Column(name = "account_type", nullable = false, length = 30)
    private String accountType;

    @Column(nullable = false, length = 30)
    private String status = "ACTIVE";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected GitHubInstallation() {
    }

    public GitHubInstallation(long githubInstallationId, String accountLogin, String accountType) {
        this.id = UUID.randomUUID();
        this.githubInstallationId = githubInstallationId;
        this.accountLogin = accountLogin;
        this.accountType = accountType;
    }

    @PrePersist
    protected void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public long getGithubInstallationId() {
        return githubInstallationId;
    }

    public String getAccountLogin() {
        return accountLogin;
    }

    public String getAccountType() {
        return accountType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public void updateAccount(String accountLogin, String accountType) {
        this.accountLogin = accountLogin;
        this.accountType = accountType;
    }
}
