package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;
import com.upgradeguard.dependency.discovery.GeneratedBuildContext;

import java.util.Comparator;
import java.util.List;

public record ContextDependencyGraph(
        GeneratedBuildContext buildContext,
        List<ModuleDependencyGraph> moduleGraphs,
        List<DiscoveryDiagnostic> diagnostics,
        boolean complete
) {
    static final Comparator<ModuleDependencyGraph> MODULE_ORDER =
            Comparator.nullsFirst(
                    Comparator.comparing(ModuleDependencyGraph::sourceFile, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(ModuleDependencyGraph::moduleCoordinates, Comparator.nullsFirst(String::compareTo))
            );

    static final Comparator<DiscoveryDiagnostic> DIAGNOSTIC_ORDER =
            Comparator.nullsFirst(
                    Comparator.comparing(DiscoveryDiagnostic::sourceFile, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(DiscoveryDiagnostic::severity, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(DiscoveryDiagnostic::message, Comparator.nullsFirst(String::compareTo))
            );

    public ContextDependencyGraph {
        moduleGraphs = moduleGraphs == null ? List.of() : moduleGraphs.stream().sorted(MODULE_ORDER).toList();
        diagnostics = diagnostics == null ? List.of() : diagnostics.stream().sorted(DIAGNOSTIC_ORDER).toList();
    }
}
