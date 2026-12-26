package com.upgradeguard.dependency.graph;

import java.nio.file.Path;
import java.util.List;

public record MavenResolverConfiguration(
        Path localRepositoryPath,
        List<RemoteRepositoryConfig> remoteRepositories,
        boolean offline
) {
    public MavenResolverConfiguration {
        remoteRepositories = remoteRepositories == null
                ? List.of()
                : List.copyOf(remoteRepositories);
    }

    public static MavenResolverConfiguration offline(Path localRepositoryPath) {
        return new MavenResolverConfiguration(
                localRepositoryPath,
                List.of(),
                true
        );
    }

    public static MavenResolverConfiguration mavenCentral(Path localRepositoryPath) {
        return new MavenResolverConfiguration(
                localRepositoryPath,
                List.of(new RemoteRepositoryConfig(
                        "central",
                        "default",
                        "https://repo.maven.apache.org/maven2/"
                )),
                false
        );
    }

    public record RemoteRepositoryConfig(String id, String type, String url) {
    }
}
