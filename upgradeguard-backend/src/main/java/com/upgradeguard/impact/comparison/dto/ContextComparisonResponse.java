package com.upgradeguard.impact.comparison.dto;

import com.upgradeguard.dependency.dto.OperatingSystemInput;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record ContextComparisonResponse(
        String contextId,
        String jdkVersion,
        OperatingSystemInput operatingSystem,
        Map<String, String> userProperties,
        Set<String> activeProfiles,
        Set<String> inactiveProfiles,
        String beforeStatus,
        String afterStatus,
        String comparisonConfidence,
        boolean hasChanges,
        List<ModuleComparisonResponse> moduleComparisons
) {
    public ContextComparisonResponse {
        userProperties = userProperties == null ? Map.of() : Map.copyOf(userProperties);
        activeProfiles = activeProfiles == null ? Set.of() : Set.copyOf(activeProfiles);
        inactiveProfiles = inactiveProfiles == null ? Set.of() : Set.copyOf(inactiveProfiles);
        moduleComparisons = moduleComparisons == null ? List.of() : List.copyOf(moduleComparisons);
    }
}
