package com.upgradeguard.impact.signature.dto;

import com.upgradeguard.dependency.dto.OperatingSystemInput;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public record ImpactSignature(
        String contextId,
        String jdkVersion,
        OperatingSystemInput operatingSystem,
        Map<String, String> userProperties,
        Set<String> activeProfiles,
        Set<String> inactiveProfiles,
        String algorithm,
        String signatureHash,
        String confidence,
        String beforeStatus,
        String afterStatus,
        boolean hasChanges,
        boolean comparable,
        List<ModuleImpactSignature> moduleSignatures,
        String canonicalPayload
) {
    public ImpactSignature {
        userProperties = userProperties == null ? Map.of() : Map.copyOf(new TreeMap<>(userProperties));
        activeProfiles = activeProfiles == null ? Set.of() : Set.copyOf(new TreeSet<>(activeProfiles));
        inactiveProfiles = inactiveProfiles == null ? Set.of() : Set.copyOf(new TreeSet<>(inactiveProfiles));
        moduleSignatures = moduleSignatures == null ? List.of() : List.copyOf(moduleSignatures);
    }
}
