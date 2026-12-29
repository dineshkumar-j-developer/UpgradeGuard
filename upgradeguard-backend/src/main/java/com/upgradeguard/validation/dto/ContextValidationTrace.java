package com.upgradeguard.validation.dto;

public record ContextValidationTrace(
        String originalContextId,
        String groupId,
        String representativeContextId,
        String confidence,
        String overallOutcome,
        ValidationResultStatus originalStatus,
        ValidationResultStatus upgradedStatus
) {
}
