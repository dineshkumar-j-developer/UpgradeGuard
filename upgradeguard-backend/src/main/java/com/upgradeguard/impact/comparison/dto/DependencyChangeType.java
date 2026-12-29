package com.upgradeguard.impact.comparison.dto;

public enum DependencyChangeType {
    ADDED,
    REMOVED,
    VERSION_CHANGED,
    SCOPE_CHANGED,
    RELATIONSHIP_CHANGED,
    EXCLUSION_CHANGED,
    NEWLY_UNRESOLVED,
    NEWLY_RESOLVED,
    MISSING_IN_INCOMPLETE_GRAPH
}
