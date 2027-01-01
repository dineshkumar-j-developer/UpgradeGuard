package com.upgradeguard.impact.analyzer.dto;

import com.upgradeguard.impact.risk.dto.ConfidenceLevel;

import java.util.List;

public record ApiCompatibilityFinding(
        String findingId,
        ApiFindingType findingType,
        String groupId,
        String artifactId,
        String originalVersion,
        String upgradedVersion,
        String affectedClass,
        String affectedMember,
        String sourceFile,
        Integer lineNumber,
        CompatibilityStatus compatibilityStatus,
        ConfidenceLevel confidenceLevel,
        String explanation,
        List<String> evidence,
        String signatureHash
) {
    public ApiCompatibilityFinding {
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }
}
