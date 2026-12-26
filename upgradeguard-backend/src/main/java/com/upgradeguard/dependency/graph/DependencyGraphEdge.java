package com.upgradeguard.dependency.graph;

import java.util.List;

public record DependencyGraphEdge(
        String from,
        String to,
        String scope,
        boolean optional,
        List<String> exclusions,
        String declaredVersion,
        boolean mediated
) {
    public DependencyGraphEdge {
        exclusions = exclusions == null ? List.of() : List.copyOf(exclusions);
    }
}
