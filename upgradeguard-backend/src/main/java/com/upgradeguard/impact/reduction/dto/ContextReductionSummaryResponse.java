package com.upgradeguard.impact.reduction.dto;

public record ContextReductionSummaryResponse(
        int originalContextCount,
        int selectedRepresentativeCount,
        int reducedContextCount,
        int equivalentGroupCount,
        int nonComparableContextCount,
        int coveredContextCount,
        boolean allContextsCovered,
        double reductionRatio
) {
}
