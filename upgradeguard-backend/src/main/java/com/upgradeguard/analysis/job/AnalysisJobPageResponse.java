package com.upgradeguard.analysis.job;

import java.util.List;

public record AnalysisJobPageResponse(
        List<AnalysisJobResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
}
