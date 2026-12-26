package com.upgradeguard.dependency.discovery;

import org.apache.maven.model.Model;

import java.util.List;

public record EffectiveModelBundle(
        String sourceFile,
        Model effectiveModel,
        Model rawModel,
        List<DiscoveryDiagnostic> diagnostics
) {
    public EffectiveModelBundle {
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
