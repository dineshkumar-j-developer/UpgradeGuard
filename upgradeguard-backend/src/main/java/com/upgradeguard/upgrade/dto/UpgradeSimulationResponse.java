package com.upgradeguard.upgrade.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;

import java.util.List;

public record UpgradeSimulationResponse(
        ProjectInfoResponse project,
        String simulationStatus,
        UpgradeSimulationSummaryResponse summary,
        List<AppliedUpgradeResponse> upgrades,
        List<ContextBeforeAfterResponse> contexts,
        List<DiagnosticResponse> diagnostics,
        String compatibilityNote
) {
    public static final String DEFAULT_COMPATIBILITY_NOTE =
            "Upgrade simulation only updates POM declarations and resolves before/after dependency graphs. "
                    + "Successful graph resolution does NOT guarantee source, binary, or runtime compatibility.";

    public UpgradeSimulationResponse {
        upgrades = upgrades == null ? List.of() : List.copyOf(upgrades);
        contexts = contexts == null ? List.of() : List.copyOf(contexts);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (compatibilityNote == null || compatibilityNote.isBlank()) {
            compatibilityNote = DEFAULT_COMPATIBILITY_NOTE;
        }
    }
}
