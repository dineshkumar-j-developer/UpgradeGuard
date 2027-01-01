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
        scope = (scope == null || scope.isBlank()) ? "compile" : scope;
        exclusions = exclusions == null
                ? List.of()
                : exclusions.stream()
                        .filter(e -> e != null && !e.isBlank())
                        .distinct()
                        .sorted()
                        .toList();
    }

    public String canonicalKey() {
        return from + "->" + to + "[" + scope + "]";
    }
}
