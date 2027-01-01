package com.upgradeguard.upgrade.persistence;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "upgrade_candidates",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_upgrade_candidate",
                columnNames = {
                        "snapshot_id",
                        "module_source_file",
                        "group_id",
                        "artifact_id",
                        "classifier",
                        "current_version",
                        "candidate_version"
                }
        )
)
public class UpgradeCandidateEntity {

    @Id
    private UUID id;

    @Column(name = "snapshot_id", nullable = false)
    private UUID snapshotId;

    @Column(name = "repository_id", nullable = false)
    private UUID repositoryId;

    @Column(name = "owner_user_id", nullable = false)
    private UUID ownerUserId;

    @Column(name = "module_source_file", nullable = false, length = 512)
    private String moduleSourceFile;

    @Column(name = "group_id", nullable = false, length = 255)
    private String groupId;

    @Column(name = "artifact_id", nullable = false, length = 255)
    private String artifactId;

    @Column(name = "classifier", nullable = false, length = 80)
    private String classifier = "";

    @Column(name = "current_version", nullable = false, length = 120)
    private String currentVersion;

    @Column(name = "candidate_version", nullable = false, length = 120)
    private String candidateVersion;

    @Column(name = "update_type", nullable = false, length = 20)
    private String updateType;

    @Column(name = "metadata_source", nullable = false, length = 512)
    private String metadataSource;

    @Column(name = "rationale", nullable = false, columnDefinition = "text")
    private String rationale;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected UpgradeCandidateEntity() {
    }

    public UpgradeCandidateEntity(
            UUID snapshotId,
            UUID repositoryId,
            UUID ownerUserId,
            String moduleSourceFile,
            String groupId,
            String artifactId,
            String classifier,
            String currentVersion,
            String candidateVersion,
            String updateType,
            String metadataSource,
            String rationale
    ) {
        this.id = UUID.randomUUID();
        this.snapshotId = snapshotId;
        this.repositoryId = repositoryId;
        this.ownerUserId = ownerUserId;
        this.moduleSourceFile = moduleSourceFile;
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.classifier = classifier == null ? "" : classifier;
        this.currentVersion = currentVersion;
        this.candidateVersion = candidateVersion;
        this.updateType = updateType;
        this.metadataSource = metadataSource;
        this.rationale = rationale;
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

    public UUID getId() {
        return id;
    }

    public UUID getSnapshotId() {
        return snapshotId;
    }

    public UUID getRepositoryId() {
        return repositoryId;
    }

    public UUID getOwnerUserId() {
        return ownerUserId;
    }

    public String getModuleSourceFile() {
        return moduleSourceFile;
    }

    public String getGroupId() {
        return groupId;
    }

    public String getArtifactId() {
        return artifactId;
    }

    public String getClassifier() {
        return classifier;
    }

    public String getCurrentVersion() {
        return currentVersion;
    }

    public String getCandidateVersion() {
        return candidateVersion;
    }

    public String getUpdateType() {
        return updateType;
    }

    public String getMetadataSource() {
        return metadataSource;
    }

    public String getRationale() {
        return rationale;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
