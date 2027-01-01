package com.upgradeguard.impact.analyzer.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;

import java.util.List;

public record SourceCodeAnalysisResult(
        String projectRoot,
        List<String> sourceRoots,
        int totalFilesDiscovered,
        int parsedFilesCount,
        int failedFilesCount,
        List<ParsedSourceFile> files,
        List<DiagnosticResponse> diagnostics
) {
    public SourceCodeAnalysisResult {
        sourceRoots = sourceRoots == null ? List.of() : List.copyOf(sourceRoots);
        files = files == null ? List.of() : List.copyOf(files);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
