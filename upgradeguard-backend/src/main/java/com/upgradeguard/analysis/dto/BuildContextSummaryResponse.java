package com.upgradeguard.analysis.dto;

import java.util.List;

public record BuildContextSummaryResponse(
        int totalContexts,
        int maxContextsLimit,
        boolean truncated,
        List<String> contextIds
) {
    public BuildContextSummaryResponse {
        contextIds = contextIds == null ? List.of() : List.copyOf(contextIds);
    }
}
