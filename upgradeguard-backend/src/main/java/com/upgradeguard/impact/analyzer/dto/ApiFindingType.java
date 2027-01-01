package com.upgradeguard.impact.analyzer.dto;

public enum ApiFindingType {
    CLASS_REMOVED,
    CLASS_RELOCATED,
    METHOD_REMOVED,
    CONSTRUCTOR_REMOVED,
    FIELD_REMOVED,
    API_COMPATIBLE,
    UNRESOLVED_REFERENCE,
    INSUFFICIENT_METADATA
}
