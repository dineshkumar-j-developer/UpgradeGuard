package com.upgradeguard.impact.analyzer.dto;

import java.util.List;

public record ParsedSourceFile(
        String sourceFile,
        String packageName,
        List<String> declaredTypes,
        List<String> imports,
        List<String> wildcardImports,
        List<String> staticImports,
        List<SourceReference> references,
        List<String> parseErrors
) {
    public ParsedSourceFile {
        declaredTypes = declaredTypes == null ? List.of() : List.copyOf(declaredTypes);
        imports = imports == null ? List.of() : List.copyOf(imports);
        wildcardImports = wildcardImports == null ? List.of() : List.copyOf(wildcardImports);
        staticImports = staticImports == null ? List.of() : List.copyOf(staticImports);
        references = references == null ? List.of() : List.copyOf(references);
        parseErrors = parseErrors == null ? List.of() : List.copyOf(parseErrors);
    }

    public boolean parsedSuccessfully() {
        return parseErrors.isEmpty();
    }
}
