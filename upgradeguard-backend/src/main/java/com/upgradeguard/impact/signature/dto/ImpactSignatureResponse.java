package com.upgradeguard.impact.signature.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;

import java.util.List;

public record ImpactSignatureResponse(
        ProjectInfoResponse project,
        String simulationStatus,
        ImpactSignatureSummaryResponse summary,
        List<ImpactSignature> signatures,
        List<DiagnosticResponse> diagnostics,
        String compatibilityNote
) {
    public static final String DEFAULT_COMPATIBILITY_NOTE =
            "Impact signatures capture deterministic structural dependency-graph changes only. "
                    + "Matching signatures do NOT prove source, binary, or runtime compatibility.";

    public ImpactSignatureResponse {
        signatures = signatures == null ? List.of() : List.copyOf(signatures);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (compatibilityNote == null || compatibilityNote.isBlank()) {
            compatibilityNote = DEFAULT_COMPATIBILITY_NOTE;
        }
    }
}
