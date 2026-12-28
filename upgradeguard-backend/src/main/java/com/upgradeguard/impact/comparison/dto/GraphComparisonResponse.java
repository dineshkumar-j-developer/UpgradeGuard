package com.upgradeguard.impact.comparison.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;

import java.util.List;

public record GraphComparisonResponse(
        ProjectInfoResponse project,
        String simulationStatus,
        GraphComparisonSummaryResponse summary,
        List<AppliedUpgradeResponse> upgrades,
        List<ContextComparisonResponse> contexts,
        List<DiagnosticResponse> diagnostics,
        String compatibilityNote
) {
    public static final String DEFAULT_COMPATIBILITY_NOTE =
            "Before/after dependency graph comparison reports structural graph differences only. "
                    + "It does NOT determine source, binary, or runtime compatibility.";

    public GraphComparisonResponse {
        upgrades = upgrades == null ? List.of() : List.copyOf(upgrades);
        contexts = contexts == null ? List.of() : List.copyOf(contexts);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (compatibilityNote == null || compatibilityNote.isBlank()) {
            compatibilityNote = DEFAULT_COMPATIBILITY_NOTE;
        }
    }
}
