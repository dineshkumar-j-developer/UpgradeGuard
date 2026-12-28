package com.upgradeguard.dependency.dto;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record GeneratedContextResponse(
        String contextId,
        String jdkVersion,
        OperatingSystemInput operatingSystem,
        Map<String, String> userProperties,
        Map<String, String> systemProperties,
        Set<String> activeProfiles,
        Set<String> inactiveProfiles,
        String rationale
) {
    public GeneratedContextResponse {
        userProperties = userProperties == null ? Map.of() : Map.copyOf(userProperties);
        systemProperties = systemProperties == null ? Map.of() : Map.copyOf(systemProperties);
        activeProfiles = activeProfiles == null ? Set.of() : Set.copyOf(activeProfiles);
        inactiveProfiles = inactiveProfiles == null ? Set.of() : Set.copyOf(inactiveProfiles);
    }
}
