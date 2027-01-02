package com.upgradeguard.validation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record ValidationResourceLimits(
        String cpus,
        String memory,
        @Min(value = 32, message = "pidsLimit must be at least 32")
        @Max(value = 1024, message = "pidsLimit cannot exceed 1024")
        Integer pidsLimit,
        @Min(value = 5, message = "timeoutSeconds must be at least 5")
        @Max(value = 900, message = "timeoutSeconds cannot exceed 900")
        Integer timeoutSeconds,
        Boolean allowNetwork
) {
    /**
     * Secure default: offline / no-network mode ({@code allowNetwork = false}).
     * Callers must explicitly opt in to online mode and the server must have an
     * isolated egress network configured (UG-SEC-003).
     */
    public static ValidationResourceLimits defaults(boolean offline) {
        return new ValidationResourceLimits("2.0", "1g", 256, 300, false);
    }

    public ValidationResourceLimits withDefaults(boolean offline) {
        return new ValidationResourceLimits(
                (cpus == null || cpus.isBlank()) ? "2.0" : cpus.trim(),
                (memory == null || memory.isBlank()) ? "1g" : memory.trim(),
                pidsLimit == null ? 256 : pidsLimit,
                timeoutSeconds == null ? 300 : timeoutSeconds,
                Boolean.TRUE.equals(allowNetwork) && !offline
        );
    }
}
