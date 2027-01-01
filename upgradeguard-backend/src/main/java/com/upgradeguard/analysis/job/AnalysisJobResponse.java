package com.upgradeguard.analysis.job;

import java.time.Instant;
import java.util.UUID;

public record AnalysisJobResponse(
        String jobId,
        String analysisId,
        String repositoryUrl,
        UUID snapshotId,
        UUID upgradedSnapshotId,
        String parentJobId,
        AnalysisJobStatus status,
        String currentStage,
        int progressPercent,
        int retryCount,
        int maxRetries,
        String failureCategory,
        String failureMessage,
        Instant createdAt,
        Instant startedAt,
        Instant lastHeartbeatAt,
        Instant completedAt,
        Instant cancelRequestedAt,
        Instant cancelledAt
) {
    public static AnalysisJobResponse from(AnalysisJobEntity e) {
        return new AnalysisJobResponse(
                e.getJobId(),
                e.getAnalysisId(),
                e.getRepositoryUrl(),
                e.getSnapshotId(),
                e.getUpgradedSnapshotId(),
                e.getParentJobId(),
                e.getStatus(),
                e.getCurrentStage(),
                e.getProgressPercent(),
                e.getRetryCount(),
                e.getMaxRetries(),
                e.getFailureCategory(),
                e.getFailureMessage(),
                e.getCreatedAt(),
                e.getStartedAt(),
                e.getLastHeartbeatAt(),
                e.getCompletedAt(),
                e.getCancelRequestedAt(),
                e.getCancelledAt()
        );
    }
}
