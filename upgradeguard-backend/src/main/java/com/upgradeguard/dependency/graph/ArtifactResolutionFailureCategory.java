package com.upgradeguard.dependency.graph;

public enum ArtifactResolutionFailureCategory {
    NONE,
    NOT_FOUND,
    OFFLINE_MISSING,
    NETWORK_UNAVAILABLE,
    REPOSITORY_UNAVAILABLE,
    AUTHENTICATION_FAILED,
    TIMEOUT,
    INVALID_ARTIFACT,
    CORRUPTED_JAR,
    UNSUPPORTED_FORMAT,
    VERSION_MISMATCH,
    UNKNOWN
}
