package com.upgradeguard.dependency.discovery;

import java.util.List;

public record BuildContextGenerationResult(
        List<GeneratedBuildContext> contexts,
        List<DiscoveryDiagnostic> diagnostics,
        int maxContextsLimit,
        boolean truncated
) {
    public BuildContextGenerationResult {
        contexts = contexts == null ? List.of() : List.copyOf(contexts);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
