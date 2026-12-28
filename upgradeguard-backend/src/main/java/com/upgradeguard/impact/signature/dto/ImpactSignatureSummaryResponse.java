package com.upgradeguard.impact.signature.dto;

public record ImpactSignatureSummaryResponse(
        int totalContexts,
        int distinctFullSignatures,
        int fullConfidenceContexts,
        int partialConfidenceContexts,
        int unavailableConfidenceContexts,
        int changedContexts,
        int unchangedContexts,
        int totalModuleSignatures
) {
}
