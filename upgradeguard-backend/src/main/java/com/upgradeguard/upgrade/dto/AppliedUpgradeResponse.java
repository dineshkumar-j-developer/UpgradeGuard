package com.upgradeguard.upgrade.dto;

import java.util.List;

public record AppliedUpgradeResponse(
        String groupId,
        String artifactId,
        String targetVersion,
        UpgradeApplicationStatus status,
        String previousVersion,
        String updatedVersion,
        VersionControlSource controlSource,
        String sourceFile,
        String profileId,
        String propertyName,
        String message,
        List<DeclarationLocationResponse> candidates
) {
    public AppliedUpgradeResponse {
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }
}
