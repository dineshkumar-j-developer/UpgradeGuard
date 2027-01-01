package com.upgradeguard.analysis.dto;

import com.upgradeguard.impact.persistence.ImpactFindingSummaryDto;

import java.time.Instant;
import java.util.UUID;

public record AnalysisSummaryItemResponse(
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
        String validationOverallStatus,
        Instant createdAt,
        UUID snapshotId,
        UUID upgradedSnapshotId,
        ImpactFindingSummaryDto findingSummary
) {
    public AnalysisSummaryItemResponse(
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
            String validationOverallStatus,
            Instant createdAt
    ) {
        this(
                analysisId, repositoryUrl, commitSha, overallStatus, riskCategory, riskScore,
                confidenceLevel, totalContexts, validatedContexts, unverifiedContexts,
                highOrCriticalContexts, passedRepresentatives, regressionCount,
                validationOverallStatus, createdAt, null, null, null
        );
    }
}
