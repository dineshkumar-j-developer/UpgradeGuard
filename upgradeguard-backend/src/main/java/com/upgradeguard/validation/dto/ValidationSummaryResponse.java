package com.upgradeguard.validation.dto;

public record ValidationSummaryResponse(
        int totalOriginalContexts,
        int validatedRepresentativeContexts,
        int passedRepresentatives,
        int regressionCount,
        int preExistingFailureCount,
        int inconclusiveCount,
        int infrastructureFailureCount,
        int timedOutCount,
        int cancelledCount
) {
}
