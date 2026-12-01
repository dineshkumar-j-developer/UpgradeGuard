package com.upgradeguard.dependency.discovery;

public record DetectedDependencyFile(
        String fileName,
        String filePath,
        String downloadUrl,
        BuildTool buildTool,
        DependencyFileRole role
) {
}