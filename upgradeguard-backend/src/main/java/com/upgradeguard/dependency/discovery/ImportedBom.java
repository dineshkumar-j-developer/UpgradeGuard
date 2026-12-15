package com.upgradeguard.dependency.discovery;

public record ImportedBom(
        String importingPom,
        String groupId,
        String artifactId,
        String version
) {
}