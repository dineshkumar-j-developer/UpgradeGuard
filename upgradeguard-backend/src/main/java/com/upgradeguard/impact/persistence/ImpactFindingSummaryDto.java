package com.upgradeguard.impact.persistence;

public record ImpactFindingSummaryDto(
        long totalFindings,
        long graphChangeCount,
        long apiCompatibilityCount,
        long sourceUsageCount,
        long confirmedBreakingCount,
        long potentialBreakingCount,
        long unresolvedCount,
        long insufficientEvidenceCount
) {
    public static ImpactFindingSummaryDto empty() {
        return new ImpactFindingSummaryDto(0, 0, 0, 0, 0, 0, 0, 0);
    }
}
