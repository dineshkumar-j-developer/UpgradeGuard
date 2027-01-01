package com.upgradeguard.impact.analyzer.dto;

public record SourceReference(
        SourceReferenceKind kind,
        String sourceFile,
        int lineNumber,
        int columnNumber,
        String packageName,
        String ownerTypeName,
        String memberName,
        Integer argumentCount,
        String rawExpression,
        String resolvedTypeName,
        boolean resolved
) {
}
