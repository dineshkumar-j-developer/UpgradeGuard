
package com.upgradeguard.dependency.discovery;

import java.util.List;

public record DependencyDiscoveryResult(
        List<DependencyDeclaration> dependencies,
        List<DiscoveryDiagnostic> diagnostics
) {
}
