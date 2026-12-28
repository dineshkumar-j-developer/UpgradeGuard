package com.upgradeguard.analysis.dto;

import java.time.Instant;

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
        Instant createdAt
) {
}
