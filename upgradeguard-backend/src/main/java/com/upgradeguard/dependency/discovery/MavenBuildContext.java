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
        Map<String, String> userProperties,
        Path projectDirectory,
        Set<String> explicitlyActiveProfiles,
        Set<String> explicitlyInactiveProfiles
) {
    public MavenBuildContext {
        systemProperties = systemProperties == null
                ? Map.of()
                : Map.copyOf(systemProperties);

        userProperties = userProperties == null
                ? Map.of()
                : Map.copyOf(userProperties);

        explicitlyActiveProfiles = explicitlyActiveProfiles == null
                ? Set.of()
                : Set.copyOf(explicitlyActiveProfiles);

        explicitlyInactiveProfiles = explicitlyInactiveProfiles == null
                ? Set.of()
                : Set.copyOf(explicitlyInactiveProfiles);
    }

    public MavenBuildContext(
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
        this(
                jdkVersion,
                osName,
                osFamily,
                osArch,
                osVersion,
                systemProperties,
                Map.of(),
                projectDirectory,
                explicitlyActiveProfiles,
                explicitlyInactiveProfiles
        );
    }
}
