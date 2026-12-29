package com.upgradeguard.dependency.dto;

import com.upgradeguard.dependency.discovery.MavenProfileDefinition;

import java.util.List;

public record BuildContextGenerationResponse(
        ProjectInfoResponse project,
        List<MavenProfileDefinition> discoveredProfiles,
        List<GeneratedContextResponse> contexts,
        int maxContextsLimit,
        boolean truncated,
        List<DiagnosticResponse> diagnostics
) {
    public BuildContextGenerationResponse {
        discoveredProfiles = discoveredProfiles == null ? List.of() : List.copyOf(discoveredProfiles);
        contexts = contexts == null ? List.of() : List.copyOf(contexts);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
