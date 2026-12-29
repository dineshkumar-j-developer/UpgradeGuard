package com.upgradeguard.github.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "github_oauth_states")
public class GitHubOAuthState {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "state_hash", length = 64, columnDefinition = "CHAR(64)")
    private String stateHash;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected GitHubOAuthState() {
    }

    public GitHubOAuthState(String stateHash, UUID userId, Instant expiresAt) {
        this.stateHash = stateHash;
        this.userId = userId;
        this.expiresAt = expiresAt;
    }

    public String getStateHash() {
        return stateHash;
    }

    public UUID getUserId() {
        return userId;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
