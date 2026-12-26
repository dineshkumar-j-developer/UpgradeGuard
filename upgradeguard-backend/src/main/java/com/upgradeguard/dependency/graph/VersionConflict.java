package com.upgradeguard.dependency.graph;

import java.util.List;

public record VersionConflict(
        String versionlessKey,
        String selectedVersion,
        String overriddenVersion,
        String reason,
        List<String> winningPath,
        List<String> overriddenPath
) {
    public VersionConflict {
        winningPath = winningPath == null ? List.of() : List.copyOf(winningPath);
        overriddenPath = overriddenPath == null ? List.of() : List.copyOf(overriddenPath);
    }
}
