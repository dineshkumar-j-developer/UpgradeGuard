package com.upgradeguard.dependency.discovery;

public record ManagedDependency(
        String groupId,
        String artifactId,
        String version,
        String scope,
        boolean optional,
        String sourceFile,
        String managementType,
        String managementSource
) {
}