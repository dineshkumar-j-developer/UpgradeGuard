package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;

import java.util.Comparator;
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
    static final Comparator<DependencyGraphNode> NODE_ORDER =
            Comparator.nullsFirst(
                    Comparator.comparingInt(DependencyGraphNode::depth)
                            .thenComparing(DependencyGraphNode::stableId, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(DependencyGraphNode::scope, Comparator.nullsFirst(String::compareTo))
            );

    static final Comparator<DependencyGraphEdge> EDGE_ORDER =
            Comparator.nullsFirst(
                    Comparator.comparing(DependencyGraphEdge::from, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(DependencyGraphEdge::to, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(DependencyGraphEdge::scope, Comparator.nullsFirst(String::compareTo))
            );

    static final Comparator<VersionConflict> CONFLICT_ORDER =
            Comparator.nullsFirst(
                    Comparator.comparing(VersionConflict::versionlessKey, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(VersionConflict::selectedVersion, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(VersionConflict::overriddenVersion, Comparator.nullsFirst(String::compareTo))
            );

    static final Comparator<UnresolvedArtifact> UNRESOLVED_ORDER =
            Comparator.nullsFirst(
                    Comparator.comparing(UnresolvedArtifact::coordinates, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(UnresolvedArtifact::requestedBy, Comparator.nullsFirst(String::compareTo))
            );

    static final Comparator<DiscoveryDiagnostic> DIAGNOSTIC_ORDER =
            Comparator.nullsFirst(
                    Comparator.comparing(DiscoveryDiagnostic::sourceFile, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(DiscoveryDiagnostic::severity, Comparator.nullsFirst(String::compareTo))
                            .thenComparing(DiscoveryDiagnostic::message, Comparator.nullsFirst(String::compareTo))
            );

    public ModuleDependencyGraph {
        nodes = nodes == null ? List.of() : nodes.stream().sorted(NODE_ORDER).toList();
        edges = edges == null ? List.of() : edges.stream().sorted(EDGE_ORDER).toList();
        versionConflicts = versionConflicts == null ? List.of() : versionConflicts.stream().sorted(CONFLICT_ORDER).toList();
        unresolvedArtifacts = unresolvedArtifacts == null ? List.of() : unresolvedArtifacts.stream().sorted(UNRESOLVED_ORDER).toList();
        diagnostics = diagnostics == null ? List.of() : diagnostics.stream().sorted(DIAGNOSTIC_ORDER).toList();
    }
}
