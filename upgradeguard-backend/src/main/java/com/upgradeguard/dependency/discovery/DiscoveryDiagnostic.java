
package com.upgradeguard.dependency.discovery;

public record DiscoveryDiagnostic(
        String sourceFile,
        String severity,
        String message
) {
}
