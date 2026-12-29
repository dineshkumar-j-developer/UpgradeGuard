package com.upgradeguard.dependency.dto;

import java.util.List;

public record GraphEdgeResponse(
        String from,
        String to,
        String scope,
        boolean optional,
        List<String> exclusions,
        String declaredVersion,
        boolean mediated
) {
    public GraphEdgeResponse {
        exclusions = exclusions == null ? List.of() : List.copyOf(exclusions);
    }
}
