package com.upgradeguard.impact.analyzer.dto;

import java.util.List;

public record ClassApiMetadata(
        String className,
        String packageName,
        String simpleName,
        int accessFlags,
        String superClass,
        List<String> interfaces,
        List<MethodApiMetadata> methods,
        List<MethodApiMetadata> constructors,
        List<FieldApiMetadata> fields,
        boolean isPublic,
        boolean isProtected,
        boolean isInterface,
        boolean isAbstract,
        boolean isDeprecated
) {
    public ClassApiMetadata {
        interfaces = interfaces == null ? List.of() : List.copyOf(interfaces);
        methods = methods == null ? List.of() : List.copyOf(methods);
        constructors = constructors == null ? List.of() : List.copyOf(constructors);
        fields = fields == null ? List.of() : List.copyOf(fields);
    }
}
