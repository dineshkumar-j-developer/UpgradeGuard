package com.upgradeguard.dependency.graph;

import java.util.List;

public record DependencyGraphNode(
        String id,
        ArtifactCoordinate coordinate,
        String scope,
        boolean optional,
        int depth,
        boolean resolved,
        List<List<String>> paths,
        String managedByVersion
) {
    public DependencyGraphNode {
        paths = paths == null ? List.of() : paths.stream().map(List::copyOf).toList();
    }
}
