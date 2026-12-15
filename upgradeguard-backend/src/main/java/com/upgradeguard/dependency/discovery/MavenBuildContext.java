
package com.upgradeguard.dependency.discovery;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

public record MavenBuildContext(
        String jdkVersion,
        String osName,
        String osFamily,
        String osArch,
        String osVersion,
        Map<String, String> systemProperties,
        Path projectDirectory,
        Set<String> explicitlyActiveProfiles,
        Set<String> explicitlyInactiveProfiles
) {
    public MavenBuildContext {
        systemProperties = systemProperties == null
                ? Map.of()
                : Map.copyOf(systemProperties);

        explicitlyActiveProfiles = explicitlyActiveProfiles == null
                ? Set.of()
                : Set.copyOf(explicitlyActiveProfiles);

        explicitlyInactiveProfiles = explicitlyInactiveProfiles == null
                ? Set.of()
                : Set.copyOf(explicitlyInactiveProfiles);
    }
}
