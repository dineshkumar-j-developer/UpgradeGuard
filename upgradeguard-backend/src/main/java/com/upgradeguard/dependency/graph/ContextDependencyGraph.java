package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;
import com.upgradeguard.dependency.discovery.GeneratedBuildContext;

import java.util.List;

public record ContextDependencyGraph(
        GeneratedBuildContext buildContext,
        List<ModuleDependencyGraph> moduleGraphs,
        List<DiscoveryDiagnostic> diagnostics,
        boolean complete
) {
    public ContextDependencyGraph {
        moduleGraphs = moduleGraphs == null ? List.of() : List.copyOf(moduleGraphs);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
