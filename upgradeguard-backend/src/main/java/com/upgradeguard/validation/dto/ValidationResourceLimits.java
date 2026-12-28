package com.upgradeguard.validation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record ValidationResourceLimits(
        String cpus,
        String memory,
        @Min(value = 32, message = "pidsLimit must be at least 32")
        @Max(value = 4096, message = "pidsLimit cannot exceed 4096")
        Integer pidsLimit,
        @Min(value = 5, message = "timeoutSeconds must be at least 5")
        @Max(value = 1800, message = "timeoutSeconds cannot exceed 1800")
        Integer timeoutSeconds,
        Boolean allowNetwork
) {
    public static ValidationResourceLimits defaults(boolean offline) {
        return new ValidationResourceLimits("2.0", "1g", 256, 300, !offline);
    }

    public ValidationResourceLimits withDefaults(boolean offline) {
        return new ValidationResourceLimits(
                (cpus == null || cpus.isBlank()) ? "2.0" : cpus.trim(),
                (memory == null || memory.isBlank()) ? "1g" : memory.trim(),
                pidsLimit == null ? 256 : pidsLimit,
                timeoutSeconds == null ? 300 : timeoutSeconds,
                allowNetwork == null ? !offline : allowNetwork
        );
    }
}
