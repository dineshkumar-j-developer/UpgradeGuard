
package com.upgradeguard.dependency.discovery;

import java.util.List;

public record DependencyDiscoveryResult(
        List<DependencyDeclaration> dependencies,
        List<DiscoveryDiagnostic> diagnostics,
        List<ManagedDependency> managedDependencies,
        List<ImportedBom> importedBoms
) {

    public DependencyDiscoveryResult(
            List<DependencyDeclaration> dependencies,
            List<DiscoveryDiagnostic> diagnostics,
            List<ManagedDependency> managedDependencies
    ) {
        this(
                dependencies,
                diagnostics,
                managedDependencies,
                List.of()
        );
    }

    public DependencyDiscoveryResult(
            List<DependencyDeclaration> dependencies,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        this(
                dependencies,
                diagnostics,
                List.of(),
                List.of()
        );
    }
}
