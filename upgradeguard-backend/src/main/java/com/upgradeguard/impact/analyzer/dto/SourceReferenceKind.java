package com.upgradeguard.impact.analyzer.dto;

public enum SourceReferenceKind {
    IMPORT,
    TYPE_REFERENCE,
    QUALIFIED_TYPE_REFERENCE,
    METHOD_INVOCATION,
    CONSTRUCTOR_INVOCATION,
    FIELD_ACCESS,
    ANNOTATION
}
