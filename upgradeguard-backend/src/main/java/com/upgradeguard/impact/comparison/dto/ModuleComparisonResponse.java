package com.upgradeguard.impact.comparison.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;

import java.util.List;

public record ModuleComparisonResponse(
        String sourceFile,
        String module,
        String beforeStatus,
        String afterStatus,
        String comparisonConfidence,
        boolean hasChanges,
        List<DependencyChangeResponse> changes,
        List<DiagnosticResponse> diagnostics
) {
    public ModuleComparisonResponse {
        changes = changes == null ? List.of() : List.copyOf(changes);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
