package com.upgradeguard.impact.analyzer.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;

import java.util.List;

public record ApiCompatibilityAnalysisResult(
        String status,
        int analyzedDependencies,
        int sourceFilesAnalyzed,
        List<ApiCompatibilityFinding> findings,
        int confirmedBreakingCount,
        int potentialBreakingCount,
        int compatibleCount,
        int unresolvedCount,
        int insufficientEvidenceCount,
        List<DiagnosticResponse> diagnostics
) {
    public ApiCompatibilityAnalysisResult {
        findings = findings == null ? List.of() : List.copyOf(findings);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    public static ApiCompatibilityAnalysisResult empty(String status, List<DiagnosticResponse> diagnostics) {
        return new ApiCompatibilityAnalysisResult(status, 0, 0, List.of(), 0, 0, 0, 0, 0, diagnostics);
    }
}
