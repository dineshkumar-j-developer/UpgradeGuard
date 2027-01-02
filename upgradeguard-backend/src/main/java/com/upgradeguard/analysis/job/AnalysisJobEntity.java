package com.upgradeguard.analysis.job;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "analysis_jobs")
public class AnalysisJobEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "job_id", nullable = false, unique = true, length = 64)
    private String jobId;

    @Column(name = "owner_user_id", nullable = false)
    private UUID ownerUserId;

    @Column(name = "analysis_id", length = 64)
    private String analysisId;

    @Column(name = "repository_url", length = 2048)
    private String repositoryUrl;

    @Column(name = "snapshot_id")
    private UUID snapshotId;

    @Column(name = "upgraded_snapshot_id")
    private UUID upgradedSnapshotId;

    @Column(name = "parent_job_id", length = 64)
    private String parentJobId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private AnalysisJobStatus status;

    @Column(name = "current_stage", length = 64)
    private String currentStage;

    @Column(name = "progress_percent", nullable = false)
    private int progressPercent;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_payload_json", nullable = false, columnDefinition = "jsonb")
    private String requestPayloadJson;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "max_retries", nullable = false)
    private int maxRetries;

    @Column(name = "failure_category", length = 64)
    private String failureCategory;

    @Column(name = "failure_message", columnDefinition = "TEXT")
    private String failureMessage;

    @Column(name = "worker_id", length = 120)
    private String workerId;

    @Column(name = "cancel_requested_at")
    private Instant cancelRequestedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "last_heartbeat_at")
    private Instant lastHeartbeatAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected AnalysisJobEntity() {
    }

    public AnalysisJobEntity(
            String jobId,
            UUID ownerUserId,
            String repositoryUrl,
            UUID snapshotId,
            UUID upgradedSnapshotId,
            String parentJobId,
            String requestPayloadJson,
            int retryCount,
            int maxRetries
    ) {
        this.jobId = jobId;
        this.ownerUserId = ownerUserId;
        this.repositoryUrl = repositoryUrl;
        this.snapshotId = snapshotId;
        this.upgradedSnapshotId = upgradedSnapshotId;
        this.parentJobId = parentJobId;
        this.status = AnalysisJobStatus.QUEUED;
        this.currentStage = "QUEUED";
        this.progressPercent = 0;
        this.requestPayloadJson = requestPayloadJson;
        this.retryCount = retryCount;
        this.maxRetries = maxRetries;
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    private void transitionTo(AnalysisJobStatus target) {
        if (!this.status.canTransitionTo(target)) {
            throw new IllegalStateException("Invalid job state transition: " + this.status + " -> " + target);
        }
        this.status = target;
    }

    public void markRunning(String workerId) {
        transitionTo(AnalysisJobStatus.RUNNING);
        Instant now = Instant.now();
        this.workerId = workerId;
        if (this.startedAt == null) {
            this.startedAt = now;
        }
        this.lastHeartbeatAt = now;
        this.currentStage = "DISCOVERY";
        this.progressPercent = Math.max(this.progressPercent, 5);
    }

    public void updateProgress(String stage, int percent) {
        this.currentStage = stage;
        this.progressPercent = Math.max(0, Math.min(100, percent));
        this.lastHeartbeatAt = Instant.now();
    }

    public void heartbeat() {
        this.lastHeartbeatAt = Instant.now();
    }

    public void markCompleted(String analysisId) {
        transitionTo(AnalysisJobStatus.COMPLETED);
        Instant now = Instant.now();
        this.analysisId = analysisId;
        this.currentStage = "COMPLETED";
        this.progressPercent = 100;
        this.lastHeartbeatAt = now;
        this.completedAt = now;
        this.failureCategory = null;
        this.failureMessage = null;
    }

    public void markFailed(String failureCategory, String sanitizedMessage) {
        transitionTo(AnalysisJobStatus.FAILED);
        Instant now = Instant.now();
        this.failureCategory = failureCategory;
        this.failureMessage = sanitizedMessage;
        this.lastHeartbeatAt = now;
        this.completedAt = now;
    }

    public void requestCancellation() {
        Instant now = Instant.now();
        if (this.status == AnalysisJobStatus.QUEUED) {
            transitionTo(AnalysisJobStatus.CANCELLED);
            this.cancelRequestedAt = now;
            this.cancelledAt = now;
            this.completedAt = now;
            this.currentStage = "CANCELLED";
        } else if (this.status == AnalysisJobStatus.RUNNING) {
            transitionTo(AnalysisJobStatus.CANCEL_REQUESTED);
            this.cancelRequestedAt = now;
            this.lastHeartbeatAt = now;
        } else {
            throw new IllegalStateException("Job " + jobId + " cannot be cancelled in status " + status + ".");
        }
    }

    public void confirmCancelled() {
        transitionTo(AnalysisJobStatus.CANCELLED);
        Instant now = Instant.now();
        this.cancelledAt = now;
        this.completedAt = now;
        this.lastHeartbeatAt = now;
        this.currentStage = "CANCELLED";
    }

    public void requeueAfterStaleLease(String note) {
        transitionTo(AnalysisJobStatus.QUEUED);
        this.retryCount++;
        this.workerId = null;
        this.currentStage = "QUEUED";
        this.progressPercent = 0;
        this.lastHeartbeatAt = Instant.now();
        this.failureCategory = "WORKER_INTERRUPTED";
        this.failureMessage = note;
    }

    /**
     * Releases a job claimed by a worker whose local executor rejected submission
     * before execution began. Does not consume an application retry attempt.
     */
    public void releaseRejectedClaim() {
        transitionTo(AnalysisJobStatus.QUEUED);
        this.workerId = null;
        this.currentStage = "QUEUED";
        this.progressPercent = 0;
        this.lastHeartbeatAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getJobId() { return jobId; }
    public UUID getOwnerUserId() { return ownerUserId; }
    public String getAnalysisId() { return analysisId; }
    public String getRepositoryUrl() { return repositoryUrl; }
    public UUID getSnapshotId() { return snapshotId; }
    public UUID getUpgradedSnapshotId() { return upgradedSnapshotId; }
    public String getParentJobId() { return parentJobId; }
    public AnalysisJobStatus getStatus() { return status; }
    public String getCurrentStage() { return currentStage; }
    public int getProgressPercent() { return progressPercent; }
    public String getRequestPayloadJson() { return requestPayloadJson; }
    public int getRetryCount() { return retryCount; }
    public int getMaxRetries() { return maxRetries; }
    public String getFailureCategory() { return failureCategory; }
    public String getFailureMessage() { return failureMessage; }
    public String getWorkerId() { return workerId; }
    public Instant getCancelRequestedAt() { return cancelRequestedAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getLastHeartbeatAt() { return lastHeartbeatAt; }
    public Instant getCompletedAt() { return completedAt; }
}
