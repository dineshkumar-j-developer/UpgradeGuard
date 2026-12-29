package com.upgradeguard.impact.comparison.dto;

import java.util.List;

public record DependencyChangeResponse(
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
        String edgeTo,
        String detail
) {
    public DependencyChangeResponse {
        beforeExclusions = beforeExclusions == null ? List.of() : List.copyOf(beforeExclusions);
        afterExclusions = afterExclusions == null ? List.of() : List.copyOf(afterExclusions);
    }
}
