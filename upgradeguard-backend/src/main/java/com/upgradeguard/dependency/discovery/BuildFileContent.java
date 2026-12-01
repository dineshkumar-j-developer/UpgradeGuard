package com.upgradeguard.dependency.discovery;

public record BuildFileContent(
        String fileName,
        String filePath,
        BuildTool buildTool,
        DependencyFileRole role,
        String content
) {
}