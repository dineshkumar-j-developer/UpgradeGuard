package com.upgradeguard.dependency.dto;

/**
 * Target operating system specification for build-context generation.
 */
public record OperatingSystemInput(
        String name,
        String family,
        String arch,
        String version
) {
}
