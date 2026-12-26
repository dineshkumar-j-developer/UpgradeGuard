package com.upgradeguard.dependency.graph;

public record UnresolvedArtifact(
        String coordinates,
        String requestedBy,
        String reason
) {
}
