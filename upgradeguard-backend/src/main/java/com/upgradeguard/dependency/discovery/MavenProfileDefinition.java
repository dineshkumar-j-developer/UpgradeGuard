
package com.upgradeguard.dependency.discovery;

public record MavenProfileDefinition(
        String sourceFile,
        String profileId,
        boolean activationPresent,
        boolean activeByDefault,
        String jdk,
        String osName,
        String osFamily,
        String osArch,
        String osVersion,
        String propertyName,
        String propertyValue,
        boolean propertyNameNegated,
        boolean propertyValueNegated,
        String fileExists,
        String fileMissing
) {
}
