package com.upgradeguard.impact.reduction.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;

import java.util.List;

public record ContextReductionResponse(
        ProjectInfoResponse project,
        String simulationStatus,
        ContextReductionSummaryResponse summary,
        List<RepresentativeContextGroup> groups,
        List<DiagnosticResponse> diagnostics,
        String compatibilityNote
) {
    public static final String DEFAULT_COMPATIBILITY_NOTE =
            "Coverage-preserving build-context reduction groups contexts by identical FULL structural "
                    + "impact signatures only. Reduced representative contexts do NOT guarantee runtime compatibility.";

    public ContextReductionResponse {
        groups = groups == null ? List.of() : List.copyOf(groups);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (compatibilityNote == null || compatibilityNote.isBlank()) {
            compatibilityNote = DEFAULT_COMPATIBILITY_NOTE;
        }
    }
}
