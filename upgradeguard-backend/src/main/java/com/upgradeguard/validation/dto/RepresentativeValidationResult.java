package com.upgradeguard.validation.dto;

import java.util.List;

public record RepresentativeValidationResult(
        String groupId,
        String representativeContextId,
        List<String> representedContextIds,
        String signatureHash,
        String confidence,
        ValidationEvidence original,
        ValidationEvidence upgraded,
        String overallOutcome
) {
    public RepresentativeValidationResult {
        representedContextIds = representedContextIds == null ? List.of() : List.copyOf(representedContextIds);
    }
}
