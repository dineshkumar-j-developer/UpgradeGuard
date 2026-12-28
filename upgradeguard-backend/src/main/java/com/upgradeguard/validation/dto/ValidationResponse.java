package com.upgradeguard.validation.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;

import java.util.List;

public record ValidationResponse(
        ProjectInfoResponse project,
        String overallStatus,
        ValidationSummaryResponse summary,
        List<RepresentativeValidationResult> representatives,
        List<ContextValidationTrace> contextTraces,
        List<DiagnosticResponse> diagnostics,
        String compatibilityNote
) {
    public static final String DEFAULT_COMPATIBILITY_NOTE =
            "Isolated Docker Maven validation reflects execution of configured build stages only. "
                    + "Infrastructure failures, timeouts, and cancellations are NOT dependency incompatibilities.";

    public ValidationResponse {
        representatives = representatives == null ? List.of() : List.copyOf(representatives);
        contextTraces = contextTraces == null ? List.of() : List.copyOf(contextTraces);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (compatibilityNote == null || compatibilityNote.isBlank()) {
            compatibilityNote = DEFAULT_COMPATIBILITY_NOTE;
        }
    }
}
