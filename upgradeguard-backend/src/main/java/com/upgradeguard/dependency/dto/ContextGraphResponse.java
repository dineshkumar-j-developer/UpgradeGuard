package com.upgradeguard.dependency.dto;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record ContextGraphResponse(
        String contextId,
        String jdkVersion,
        OperatingSystemInput operatingSystem,
        Map<String, String> userProperties,
        Set<String> activeProfiles,
        Set<String> inactiveProfiles,
        boolean complete,
        String resolutionStatus,
        List<ModuleGraphResponse> moduleGraphs,
        List<DiagnosticResponse> diagnostics
) {
    public ContextGraphResponse {
        userProperties = userProperties == null ? Map.of() : Map.copyOf(userProperties);
        activeProfiles = activeProfiles == null ? Set.of() : Set.copyOf(activeProfiles);
        inactiveProfiles = inactiveProfiles == null ? Set.of() : Set.copyOf(inactiveProfiles);
        moduleGraphs = moduleGraphs == null ? List.of() : List.copyOf(moduleGraphs);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
