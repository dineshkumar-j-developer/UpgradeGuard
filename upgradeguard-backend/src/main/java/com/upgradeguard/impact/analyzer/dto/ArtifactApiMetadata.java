package com.upgradeguard.impact.analyzer.dto;

import java.util.Map;
import java.util.Set;

public record ArtifactApiMetadata(
        String groupId,
        String artifactId,
        String version,
        String jarPath,
        boolean available,
        Map<String, ClassApiMetadata> classes,
        Set<String> packages,
        String diagnostic
) {
    public ArtifactApiMetadata {
        classes = classes == null ? Map.of() : Map.copyOf(classes);
        packages = packages == null ? Set.of() : Set.copyOf(packages);
    }

    public static ArtifactApiMetadata unavailable(String groupId, String artifactId, String version, String reason) {
        return new ArtifactApiMetadata(groupId, artifactId, version, null, false, Map.of(), Set.of(), reason);
    }

    public String versionlessKey() {
        return groupId + ":" + artifactId;
    }
}
