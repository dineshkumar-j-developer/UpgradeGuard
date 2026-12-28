package com.upgradeguard.dependency.dto;

public record UnresolvedArtifactResponse(
        String coordinates,
        String requestedBy,
        String reason
) {
}
