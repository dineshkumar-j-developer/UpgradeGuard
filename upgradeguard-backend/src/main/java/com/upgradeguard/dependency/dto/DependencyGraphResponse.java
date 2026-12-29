package com.upgradeguard.dependency.dto;

import java.util.List;

public record DependencyGraphResponse(
        ProjectInfoResponse project,
        GraphSummaryResponse summary,
        int maxContextsLimit,
        boolean truncated,
        List<ContextGraphResponse> contexts,
        List<DiagnosticResponse> diagnostics
) {
    public DependencyGraphResponse {
        contexts = contexts == null ? List.of() : List.copyOf(contexts);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
