
package com.upgradeguard.dependency.discovery;

public record DependencyDeclaration(
        String groupId,
        String artifactId,
        String version,
        String scope,
        boolean optional,
        String sourceFile,
        String declarationType
) {
}
