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
        id = (id == null || id.isBlank())
                ? (coordinate != null && hasRequiredCoordinates(coordinate) ? coordinate.coordinates() : id)
                : id;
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

    private static boolean hasRequiredCoordinates(ArtifactCoordinate coord) {
        return coord.groupId() != null && !coord.groupId().isBlank()
                && coord.artifactId() != null && !coord.artifactId().isBlank();
    }

    public boolean isDirect() {
        return depth == 1;
    }

    public boolean isTransitive() {
        return depth > 1;
    }

    public String stableId() {
        return id == null ? "" : id;
    }
}
