package com.upgradeguard.upgrade.dto;

public record DeclarationLocationResponse(
        String sourceFile,
        VersionControlSource controlSource,
        String profileId,
        String propertyName,
        String rawVersionExpression,
        String resolvedVersion,
        boolean modifiable,
        String detail
) {
}
