package com.upgradeguard.dependency.graph;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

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
        scope = (scope == null || scope.isBlank()) ? "compile" : scope;
        paths = paths == null
                ? List.of()
                : paths.stream()
                        .filter(Objects::nonNull)
                        .map(p -> p.stream().filter(Objects::nonNull).toList())
                        .distinct()
                        .sorted(Comparator.comparing(p -> String.join(" -> ", p)))
                        .toList();
    }

    public boolean isDirect() {
        return depth == 1;
    }

    public boolean isTransitive() {
        return depth > 1;
    }

    public String stableId() {
        return (id != null && !id.isBlank())
                ? id
                : (coordinate != null ? coordinate.coordinates() : "");
    }
}
