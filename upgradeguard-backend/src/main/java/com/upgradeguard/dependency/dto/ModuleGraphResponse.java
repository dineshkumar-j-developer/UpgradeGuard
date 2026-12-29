package com.upgradeguard.dependency.dto;

import java.util.List;

public record ModuleGraphResponse(
        String module,
        String sourceFile,
        boolean complete,
        String resolutionStatus,
        List<GraphNodeResponse> nodes,
        List<GraphEdgeResponse> edges,
        List<VersionConflictResponse> versionConflicts,
        List<UnresolvedArtifactResponse> unresolvedArtifacts,
        List<DiagnosticResponse> diagnostics
) {
    public ModuleGraphResponse {
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
        edges = edges == null ? List.of() : List.copyOf(edges);
        versionConflicts = versionConflicts == null ? List.of() : List.copyOf(versionConflicts);
        unresolvedArtifacts = unresolvedArtifacts == null ? List.of() : List.copyOf(unresolvedArtifacts);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
