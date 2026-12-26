package com.upgradeguard.dependency.graph;

public record ArtifactCoordinate(
        String groupId,
        String artifactId,
        String extension,
        String classifier,
        String version
) {
    public ArtifactCoordinate {
        extension = (extension == null || extension.isBlank()) ? "jar" : extension;
        classifier = classifier == null ? "" : classifier;
        version = version == null ? "" : version;
    }

    public String versionlessKey() {
        return classifier.isEmpty()
                ? groupId + ":" + artifactId + ":" + extension
                : groupId + ":" + artifactId + ":" + extension + ":" + classifier;
    }

    public String coordinates() {
        return versionlessKey() + ":" + version;
    }
}
