package com.upgradeguard.impact.analyzer.dto;

import java.util.ArrayList;
import java.util.List;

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
    private static final int ACC_VARARGS = 0x0080;

    public boolean isConstructor() {
        return "<init>".equals(name);
    }

    public boolean isAccessibleOutsidePackage() {
        return isPublic || isProtected;
    }

    public boolean isVarargs() {
        return (accessFlags & ACC_VARARGS) != 0;
    }

    public List<String> parameterTypes() {
        return parseParameterTypes(descriptor);
    }

    public String returnType() {
        return parseReturnType(descriptor);
    }

    public String signatureLabel() {
        return name + "(" + String.join(", ", parameterTypes()) + ")";
    }

    public static List<String> parseParameterTypes(String descriptor) {
        if (descriptor == null || !descriptor.startsWith("(")) {
            return List.of();
        }
        int end = descriptor.indexOf(')');
        if (end < 0) {
            return List.of();
        }
        List<String> types = new ArrayList<>();
        int i = 1;
        while (i < end) {
            int arrayDims = 0;
            while (i < end && descriptor.charAt(i) == '[') {
                arrayDims++;
                i++;
            }
            if (i >= end) {
                break;
            }
            String base;
            char ch = descriptor.charAt(i);
            if (ch == 'L') {
                int semi = descriptor.indexOf(';', i);
                if (semi < 0 || semi > end) {
                    break;
                }
                base = descriptor.substring(i + 1, semi).replace('/', '.');
                i = semi + 1;
            } else {
                base = primitiveName(ch);
                i++;
            }
            types.add(base + "[]".repeat(arrayDims));
        }
        return List.copyOf(types);
    }

    public static String parseReturnType(String descriptor) {
        if (descriptor == null) {
            return "?";
        }
        int end = descriptor.indexOf(')');
        if (end < 0 || end + 1 >= descriptor.length()) {
            return "?";
        }
        int i = end + 1;
        int arrayDims = 0;
        while (i < descriptor.length() && descriptor.charAt(i) == '[') {
            arrayDims++;
            i++;
        }
        if (i >= descriptor.length()) {
            return "?";
        }
        char ch = descriptor.charAt(i);
        String base;
        if (ch == 'L') {
            int semi = descriptor.indexOf(';', i);
            if (semi < 0) {
                return "?";
            }
            base = descriptor.substring(i + 1, semi).replace('/', '.');
        } else {
            base = primitiveName(ch);
        }
        return base + "[]".repeat(arrayDims);
    }

    private static String primitiveName(char ch) {
        return switch (ch) {
            case 'B' -> "byte";
            case 'C' -> "char";
            case 'D' -> "double";
            case 'F' -> "float";
            case 'I' -> "int";
            case 'J' -> "long";
            case 'S' -> "short";
            case 'Z' -> "boolean";
            case 'V' -> "void";
            default -> "?";
        };
    }
}
