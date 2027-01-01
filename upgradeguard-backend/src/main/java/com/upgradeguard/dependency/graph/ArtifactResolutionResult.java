package com.upgradeguard.dependency.graph;

import java.nio.file.Path;

public record ArtifactResolutionResult(
        ArtifactCoordinate coordinate,
        ArtifactResolutionStatus status,
        Path resolvedPath,
        boolean cachedLocally,
        ArtifactResolutionFailureCategory failureCategory,
        String message
) {
    public ArtifactResolutionResult {
        failureCategory = failureCategory == null ? ArtifactResolutionFailureCategory.NONE : failureCategory;
    }

    public boolean isResolved() {
        return (status == ArtifactResolutionStatus.RESOLVED_LOCAL
                || status == ArtifactResolutionStatus.RESOLVED_REMOTE)
                && resolvedPath != null;
    }

    public static ArtifactResolutionResult resolvedLocal(ArtifactCoordinate coordinate, Path path) {
        return new ArtifactResolutionResult(
                coordinate,
                ArtifactResolutionStatus.RESOLVED_LOCAL,
                path,
                true,
                ArtifactResolutionFailureCategory.NONE,
                "Resolved from local Maven repository."
        );
    }

    public static ArtifactResolutionResult resolvedRemote(ArtifactCoordinate coordinate, Path path) {
        return new ArtifactResolutionResult(
                coordinate,
                ArtifactResolutionStatus.RESOLVED_REMOTE,
                path,
                false,
                ArtifactResolutionFailureCategory.NONE,
                "Resolved from configured remote Maven repository and cached locally."
        );
    }

    public static ArtifactResolutionResult failed(
            ArtifactCoordinate coordinate,
            ArtifactResolutionFailureCategory category,
            String message
    ) {
        return new ArtifactResolutionResult(
                coordinate,
                ArtifactResolutionStatus.FAILED,
                null,
                false,
                category,
                message
        );
    }
}
