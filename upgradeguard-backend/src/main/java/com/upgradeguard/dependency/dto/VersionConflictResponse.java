package com.upgradeguard.dependency.dto;

import java.util.List;

public record VersionConflictResponse(
        String versionlessKey,
        String selectedVersion,
        String overriddenVersion,
        String reason,
        List<String> winningPath,
        List<String> overriddenPath
) {
    public VersionConflictResponse {
        winningPath = winningPath == null ? List.of() : List.copyOf(winningPath);
        overriddenPath = overriddenPath == null ? List.of() : List.copyOf(overriddenPath);
    }
}
