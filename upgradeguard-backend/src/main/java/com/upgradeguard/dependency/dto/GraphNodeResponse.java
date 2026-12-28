package com.upgradeguard.dependency.dto;

import java.util.List;

public record GraphNodeResponse(
        String id,
        String groupId,
        String artifactId,
        String extension,
        String classifier,
        String version,
        String scope,
        boolean optional,
        int depth,
        boolean resolved,
        List<List<String>> paths,
        String managedByVersion
) {
    public GraphNodeResponse {
        paths = paths == null ? List.of() : paths.stream().map(List::copyOf).toList();
    }
}
