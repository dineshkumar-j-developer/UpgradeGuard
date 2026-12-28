package com.upgradeguard.dependency.dto;

import java.util.List;

public record GraphSummaryResponse(
        int totalContexts,
        int totalModules,
        int completeGraphs,
        int partialGraphs,
        int failedGraphs
) {
}
