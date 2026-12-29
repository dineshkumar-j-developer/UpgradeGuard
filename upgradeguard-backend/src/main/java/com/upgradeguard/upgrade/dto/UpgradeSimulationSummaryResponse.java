package com.upgradeguard.upgrade.dto;

public record UpgradeSimulationSummaryResponse(
        int requestedUpgrades,
        int appliedUpgrades,
        int ambiguousUpgrades,
        int unsupportedUpgrades,
        int notFoundUpgrades,
        int unchangedUpgrades,
        int totalContexts,
        int beforeCompleteGraphs,
        int beforePartialGraphs,
        int beforeFailedGraphs,
        int afterCompleteGraphs,
        int afterPartialGraphs,
        int afterFailedGraphs
) {
}
