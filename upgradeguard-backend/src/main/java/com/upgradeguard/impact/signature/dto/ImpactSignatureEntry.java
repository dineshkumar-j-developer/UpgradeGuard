package com.upgradeguard.impact.signature.dto;

import com.upgradeguard.impact.comparison.dto.DependencyChangeType;

import java.util.List;

public record ImpactSignatureEntry(
        DependencyChangeType changeType,
        String versionlessKey,
        String beforeVersion,
        String afterVersion,
        String beforeScope,
        String afterScope,
        Integer beforeDepth,
        Integer afterDepth,
        Boolean beforeOptional,
        Boolean afterOptional,
        List<String> beforeExclusions,
        List<String> afterExclusions,
        String edgeFrom,
        String edgeTo
) {
    public ImpactSignatureEntry {
        beforeExclusions = beforeExclusions == null ? List.of() : beforeExclusions.stream().sorted().toList();
        afterExclusions = afterExclusions == null ? List.of() : afterExclusions.stream().sorted().toList();
    }
}
