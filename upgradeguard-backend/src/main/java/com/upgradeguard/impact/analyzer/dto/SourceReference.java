package com.upgradeguard.impact.analyzer.dto;

import java.util.List;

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
        boolean resolved,
        List<String> argumentTypes,
        boolean staticTarget
) {
    public SourceReference {
        argumentTypes = argumentTypes == null ? List.of() : List.copyOf(argumentTypes);
    }

    public SourceReference(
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
        this(kind, sourceFile, lineNumber, columnNumber, packageName, ownerTypeName,
                memberName, argumentCount, rawExpression, resolvedTypeName, resolved, List.of(), false);
    }
}
