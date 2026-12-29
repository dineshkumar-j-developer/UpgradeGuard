package com.upgradeguard.analysis.dto;

public record StageExecutionRecord(
        String stage,
        AnalysisStageStatus status,
        long durationMs,
        String detail
) {
}
