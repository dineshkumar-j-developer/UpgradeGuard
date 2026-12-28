package com.upgradeguard.dependency.dto;

public record DiagnosticResponse(
        String sourceFile,
        String severity,
        String message
) {
}
