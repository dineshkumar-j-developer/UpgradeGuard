package com.upgradeguard.analysis.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "analysis_upgrade_proposals")
public class AnalysisUpgradeProposalEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_run_id", nullable = false)
    private AnalysisRunEntity analysisRun;

    @Column(name = "group_id", nullable = false, length = 256)
    private String groupId;

    @Column(name = "artifact_id", nullable = false, length = 256)
    private String artifactId;

    @Column(name = "target_version", nullable = false, length = 128)
    private String targetVersion;

    @Column(name = "previous_version", length = 128)
    private String previousVersion;

    @Column(name = "updated_version", length = 128)
    private String updatedVersion;

    @Column(name = "application_status", nullable = false, length = 40)
    private String applicationStatus;

    @Column(name = "control_source", length = 64)
    private String controlSource;

    @Column(name = "source_file", length = 512)
    private String sourceFile;

    @Column(name = "profile_id", length = 256)
    private String profileId;

    @Column(name = "property_name", length = 256)
    private String propertyName;

    @Column(name = "message", columnDefinition = "TEXT")
    private String message;

    protected AnalysisUpgradeProposalEntity() {
    }

    public AnalysisUpgradeProposalEntity(
            String groupId,
            String artifactId,
            String targetVersion,
            String previousVersion,
            String updatedVersion,
            String applicationStatus,
            String controlSource,
            String sourceFile,
            String profileId,
            String propertyName,
            String message
    ) {
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.targetVersion = targetVersion;
        this.previousVersion = previousVersion;
        this.updatedVersion = updatedVersion;
        this.applicationStatus = applicationStatus;
        this.controlSource = controlSource;
        this.sourceFile = sourceFile;
        this.profileId = profileId;
        this.propertyName = propertyName;
        this.message = message;
    }

    void setAnalysisRun(AnalysisRunEntity analysisRun) {
        this.analysisRun = analysisRun;
    }

    public UUID getId() { return id; }
    public String getGroupId() { return groupId; }
    public String getArtifactId() { return artifactId; }
    public String getTargetVersion() { return targetVersion; }
    public String getPreviousVersion() { return previousVersion; }
    public String getUpdatedVersion() { return updatedVersion; }
    public String getApplicationStatus() { return applicationStatus; }
    public String getControlSource() { return controlSource; }
    public String getSourceFile() { return sourceFile; }
    public String getProfileId() { return profileId; }
    public String getPropertyName() { return propertyName; }
    public String getMessage() { return message; }
}
