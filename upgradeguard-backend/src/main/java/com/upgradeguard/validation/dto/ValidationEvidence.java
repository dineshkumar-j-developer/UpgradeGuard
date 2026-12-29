package com.upgradeguard.validation.dto;

public record ValidationEvidence(
        SnapshotKind snapshotKind,
        String contextId,
        String containerName,
        ValidationResultStatus status,
        Integer exitCode,
        ValidationStage failedStage,
        long durationMs,
        String command,
        String logs,
        String errorSummary,
        boolean cleanedUp
) {
}
