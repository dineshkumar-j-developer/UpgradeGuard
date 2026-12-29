package com.upgradeguard.analysis.dto;

import java.util.List;

public record AnalysisHistoryPageResponse(
        List<AnalysisSummaryItemResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public AnalysisHistoryPageResponse {
        content = content == null ? List.of() : List.copyOf(content);
    }
}
