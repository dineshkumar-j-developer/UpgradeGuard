package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;

import java.util.List;

public record ModuleDependencyGraph(
        String sourceFile,
        String moduleCoordinates,
        List<DependencyGraphNode> nodes,
        List<DependencyGraphEdge> edges,
        List<VersionConflict> versionConflicts,
        List<UnresolvedArtifact> unresolvedArtifacts,
        List<DiscoveryDiagnostic> diagnostics,
        boolean complete
) {
    public ModuleDependencyGraph {
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
        edges = edges == null ? List.of() : List.copyOf(edges);
        versionConflicts = versionConflicts == null ? List.of() : List.copyOf(versionConflicts);
        unresolvedArtifacts = unresolvedArtifacts == null ? List.of() : List.copyOf(unresolvedArtifacts);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
