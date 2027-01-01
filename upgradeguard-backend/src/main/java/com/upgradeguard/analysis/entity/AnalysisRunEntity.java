package com.upgradeguard.analysis.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "analysis_runs")
public class AnalysisRunEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "analysis_id", nullable = false, unique = true, length = 64)
    private String analysisId;

    @Column(name = "owner_user_id")
    private UUID ownerUserId;

    @Column(name = "snapshot_id")
    private UUID snapshotId;

    @Column(name = "upgraded_snapshot_id")
    private UUID upgradedSnapshotId;

    @Column(name = "repository_url", length = 2048)
    private String repositoryUrl;

    @Column(name = "commit_sha", length = 128)
    private String commitSha;

    @Column(name = "overall_status", nullable = false, length = 40)
    private String overallStatus;

    @Column(name = "risk_category", length = 40)
    private String riskCategory;

    @Column(name = "risk_score")
    private Integer riskScore;

    @Column(name = "confidence_level", length = 20)
    private String confidenceLevel;

    @Column(name = "total_contexts", nullable = false)
    private int totalContexts;

    @Column(name = "validated_contexts", nullable = false)
    private int validatedContexts;

    @Column(name = "unverified_contexts", nullable = false)
    private int unverifiedContexts;

    @Column(name = "high_or_critical_contexts", nullable = false)
    private int highOrCriticalContexts;

    @Column(name = "passed_representatives", nullable = false)
    private int passedRepresentatives;

    @Column(name = "regression_count", nullable = false)
    private int regressionCount;

    @Column(name = "inconclusive_count", nullable = false)
    private int inconclusiveCount;

    @Column(name = "infrastructure_failure_count", nullable = false)
    private int infrastructureFailureCount;

    @Column(name = "timed_out_count", nullable = false)
    private int timedOutCount;

    @Column(name = "validation_overall_status", length = 40)
    private String validationOverallStatus;

    @Column(name = "risk_explanation", columnDefinition = "TEXT")
    private String riskExplanation;

    @Column(name = "compatibility_note", columnDefinition = "TEXT")
    private String compatibilityNote;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "full_result_json", nullable = false, columnDefinition = "jsonb")
    private String fullResultJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "analysisRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AnalysisUpgradeProposalEntity> upgrades = new ArrayList<>();

    @OneToMany(mappedBy = "analysisRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AnalysisStageExecutionEntity> stages = new ArrayList<>();

    @OneToMany(mappedBy = "analysisRun", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AnalysisDiagnosticEntity> diagnostics = new ArrayList<>();

    protected AnalysisRunEntity() {
    }

    public AnalysisRunEntity(
            String analysisId,
            String repositoryUrl,
            String commitSha,
            String overallStatus,
            String riskCategory,
            Integer riskScore,
            String confidenceLevel,
            int totalContexts,
            int validatedContexts,
            int unverifiedContexts,
            int highOrCriticalContexts,
            int passedRepresentatives,
            int regressionCount,
            int inconclusiveCount,
            int infrastructureFailureCount,
            int timedOutCount,
            String validationOverallStatus,
            String riskExplanation,
            String compatibilityNote,
            String fullResultJson
    ) {
        this.analysisId = analysisId;
        this.repositoryUrl = repositoryUrl;
        this.commitSha = commitSha;
        this.overallStatus = overallStatus;
        this.riskCategory = riskCategory;
        this.riskScore = riskScore;
        this.confidenceLevel = confidenceLevel;
        this.totalContexts = totalContexts;
        this.validatedContexts = validatedContexts;
        this.unverifiedContexts = unverifiedContexts;
        this.highOrCriticalContexts = highOrCriticalContexts;
        this.passedRepresentatives = passedRepresentatives;
        this.regressionCount = regressionCount;
        this.inconclusiveCount = inconclusiveCount;
        this.infrastructureFailureCount = infrastructureFailureCount;
        this.timedOutCount = timedOutCount;
        this.validationOverallStatus = validationOverallStatus;
        this.riskExplanation = riskExplanation;
        this.compatibilityNote = compatibilityNote;
        this.fullResultJson = fullResultJson;
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public void addUpgrade(AnalysisUpgradeProposalEntity upgrade) {
        upgrade.setAnalysisRun(this);
        this.upgrades.add(upgrade);
    }

    public void addStage(AnalysisStageExecutionEntity stage) {
        stage.setAnalysisRun(this);
        this.stages.add(stage);
    }

    public void addDiagnostic(AnalysisDiagnosticEntity diagnostic) {
        diagnostic.setAnalysisRun(this);
        this.diagnostics.add(diagnostic);
    }

    public void linkOwnershipAndSnapshots(UUID ownerUserId, UUID snapshotId, UUID upgradedSnapshotId) {
        this.ownerUserId = ownerUserId;
        this.snapshotId = snapshotId;
        this.upgradedSnapshotId = upgradedSnapshotId;
    }

    public UUID getId() { return id; }
    public String getAnalysisId() { return analysisId; }
    public UUID getOwnerUserId() { return ownerUserId; }
    public UUID getSnapshotId() { return snapshotId; }
    public UUID getUpgradedSnapshotId() { return upgradedSnapshotId; }
    public String getRepositoryUrl() { return repositoryUrl; }
    public String getCommitSha() { return commitSha; }
    public String getOverallStatus() { return overallStatus; }
    public String getRiskCategory() { return riskCategory; }
    public Integer getRiskScore() { return riskScore; }
    public String getConfidenceLevel() { return confidenceLevel; }
    public int getTotalContexts() { return totalContexts; }
    public int getValidatedContexts() { return validatedContexts; }
    public int getUnverifiedContexts() { return unverifiedContexts; }
    public int getHighOrCriticalContexts() { return highOrCriticalContexts; }
    public int getPassedRepresentatives() { return passedRepresentatives; }
    public int getRegressionCount() { return regressionCount; }
    public int getInconclusiveCount() { return inconclusiveCount; }
    public int getInfrastructureFailureCount() { return infrastructureFailureCount; }
    public int getTimedOutCount() { return timedOutCount; }
    public String getValidationOverallStatus() { return validationOverallStatus; }
    public String getRiskExplanation() { return riskExplanation; }
    public String getCompatibilityNote() { return compatibilityNote; }
    public String getFullResultJson() { return fullResultJson; }
    public Instant getCreatedAt() { return createdAt; }
    public List<AnalysisUpgradeProposalEntity> getUpgrades() { return upgrades; }
    public List<AnalysisStageExecutionEntity> getStages() { return stages; }
    public List<AnalysisDiagnosticEntity> getDiagnostics() { return diagnostics; }
}
