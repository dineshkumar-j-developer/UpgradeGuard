package com.upgradeguard.impact.analyzer.dto;

public record MethodApiMetadata(
        String name,
        String descriptor,
        int parameterCount,
        int accessFlags,
        boolean isPublic,
        boolean isProtected,
        boolean isStatic,
        boolean isDeprecated
) {
    public boolean isConstructor() {
        return "<init>".equals(name);
    }

    public boolean isAccessibleOutsidePackage() {
        return isPublic || isProtected;
    }
}
