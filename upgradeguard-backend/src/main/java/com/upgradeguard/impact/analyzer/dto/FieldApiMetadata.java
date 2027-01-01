package com.upgradeguard.impact.analyzer.dto;

public record FieldApiMetadata(
        String name,
        String descriptor,
        int accessFlags,
        boolean isPublic,
        boolean isProtected,
        boolean isStatic,
        boolean isDeprecated
) {
    public boolean isAccessibleOutsidePackage() {
        return isPublic || isProtected;
    }
}
