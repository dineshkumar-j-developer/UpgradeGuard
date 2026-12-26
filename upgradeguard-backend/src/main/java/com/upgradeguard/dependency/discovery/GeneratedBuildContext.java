package com.upgradeguard.dependency.discovery;

import java.util.Set;

public record GeneratedBuildContext(
        String contextId,
        MavenBuildContext context,
        Set<String> activeProfileIds,
        Set<String> inactiveProfileIds,
        String rationale
) {
    public GeneratedBuildContext {
        activeProfileIds = activeProfileIds == null
                ? Set.of()
                : Set.copyOf(activeProfileIds);
        inactiveProfileIds = inactiveProfileIds == null
                ? Set.of()
                : Set.copyOf(inactiveProfileIds);
    }
}
