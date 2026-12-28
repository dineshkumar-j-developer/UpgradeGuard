package com.upgradeguard.upgrade.dto;

import com.upgradeguard.dependency.dto.ContextGraphResponse;
import com.upgradeguard.dependency.dto.OperatingSystemInput;

import java.util.Map;
import java.util.Set;

public record ContextBeforeAfterResponse(
        String contextId,
        String jdkVersion,
        OperatingSystemInput operatingSystem,
        Map<String, String> userProperties,
        Set<String> activeProfiles,
        Set<String> inactiveProfiles,
        ContextGraphResponse before,
        ContextGraphResponse after
) {
    public ContextBeforeAfterResponse {
        userProperties = userProperties == null ? Map.of() : Map.copyOf(userProperties);
        activeProfiles = activeProfiles == null ? Set.of() : Set.copyOf(activeProfiles);
        inactiveProfiles = inactiveProfiles == null ? Set.of() : Set.copyOf(inactiveProfiles);
    }
}
