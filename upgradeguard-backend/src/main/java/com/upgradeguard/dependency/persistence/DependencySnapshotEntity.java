package com.upgradeguard.dependency.persistence;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "dependency_snapshots")
public class DependencySnapshotEntity {

    @Id
    private UUID id;

    @Column(name = "repository_id", nullable = false)
    private UUID repositoryId;

    @Column(name = "owner_user_id", nullable = false)
    private UUID ownerUserId;

    @Column(name = "analysis_run_id")
    private UUID analysisRunId;

    @Column(name = "commit_sha", length = 128)
    private String commitSha;

    @Column(name = "context_key", nullable = false, length = 120)
    private String contextKey;

    @Column(nullable = false, length = 30)
    private String status;

    @Column(nullable = false)
    private boolean complete;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "diagnostics_json", nullable = false, columnDefinition = "jsonb")
    private String diagnosticsJson = "[]";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "snapshot", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DependencySnapshotModuleEntity> modules = new ArrayList<>();

    protected DependencySnapshotEntity() {
    }

    public DependencySnapshotEntity(
            UUID repositoryId,
            UUID ownerUserId,
            UUID analysisRunId,
            String commitSha,
            String contextKey,
            String status,
            boolean complete,
            String diagnosticsJson
    ) {
        this.id = UUID.randomUUID();
        this.repositoryId = repositoryId;
        this.ownerUserId = ownerUserId;
        this.analysisRunId = analysisRunId;
        this.commitSha = commitSha;
        this.contextKey = contextKey;
        this.status = status;
        this.complete = complete;
        this.diagnosticsJson = diagnosticsJson == null ? "[]" : diagnosticsJson;
    }

    @PrePersist
    protected void onCreate() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public void addModule(DependencySnapshotModuleEntity module) {
        module.setSnapshot(this);
        modules.add(module);
    }

    public UUID getId() {
        return id;
    }

    public UUID getRepositoryId() {
        return repositoryId;
    }

    public UUID getOwnerUserId() {
        return ownerUserId;
    }

    public UUID getAnalysisRunId() {
        return analysisRunId;
    }

    public void linkAnalysisRun(UUID analysisRunId) {
        this.analysisRunId = analysisRunId;
    }

    public String getCommitSha() {
        return commitSha;
    }

    public String getContextKey() {
        return contextKey;
    }

    public String getStatus() {
        return status;
    }

    public boolean isComplete() {
        return complete;
    }

    public String getDiagnosticsJson() {
        return diagnosticsJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<DependencySnapshotModuleEntity> getModules() {
        return modules;
    }
}
