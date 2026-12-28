package com.upgradeguard.impact.comparison.dto;

public record GraphComparisonSummaryResponse(
        int totalContexts,
        int changedContexts,
        int totalModules,
        int changedModules,
        int addedDependencies,
        int removedDependencies,
        int versionChanges,
        int scopeChanges,
        int relationshipChanges,
        int exclusionChanges,
        int newlyUnresolvedArtifacts,
        int newlyResolvedArtifacts,
        int incompleteMissingEntries
) {
}
