package com.upgradeguard.dependency.discovery;

import com.upgradeguard.github.dto.GitHubTreeItemResponse;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class DependencyFileDetector {

    public List<DetectedDependencyFile> detect(
            List<GitHubTreeItemResponse> files
    ) {

        List<DetectedDependencyFile> detectedFiles = new ArrayList<>();

        for (GitHubTreeItemResponse file : files) {

            if (!"blob".equals(file.type())) {
                continue;
            }

            String fileName = file.path()
                    .substring(file.path().lastIndexOf('/') + 1);

            BuildTool buildTool = identifyBuildTool(fileName);

            if (buildTool == null) {
                continue;
            }

            DependencyFileRole role = identifyRole(file.path());

            detectedFiles.add(
                    new DetectedDependencyFile(
                            fileName,
                            file.path(),
                            null,
                            buildTool,
                            role
                    )
            );
        }

        return detectedFiles;
    }

    private BuildTool identifyBuildTool(String fileName) {

        return switch (fileName) {
            case "pom.xml" -> BuildTool.MAVEN;
            case "build.gradle" -> BuildTool.GRADLE;
            case "build.gradle.kts" -> BuildTool.GRADLE_KOTLIN;
            default -> null;
        };
    }


    private DependencyFileRole identifyRole(String filePath) {

        String path = "/" + filePath.toLowerCase(Locale.ROOT) + "/";

        if (path.contains("/.github/")
                || path.contains("/.gitlab/")
                || path.contains("/.circleci/")
                || path.contains("/.buildkite/")) {

            return DependencyFileRole.BUILD_INFRASTRUCTURE;
        }

        if (path.contains("/src/test/")
                || path.contains("/src/it/")
                || path.contains("/src/inttest/")
                || path.contains("/src/integrationtest/")
                || path.contains("/src/dockertest/")
                || path.contains("/test-fixtures/")
                || path.contains("/fixtures/")) {

            return DependencyFileRole.TEST_FIXTURE;
        }

        if (path.contains("/examples/")
                || path.contains("-examples/")
                || path.contains("/samples/")
                || path.contains("-samples/")
                || path.contains("/demo/")
                || path.contains("-demo/")) {

            return DependencyFileRole.EXAMPLE_PROJECT;
        }

        if (path.contains("/docs/")
                || path.contains("-docs/")
                || path.contains("/documentation/")
                || path.contains("-documentation/")) {

            return DependencyFileRole.DOCUMENTATION;
        }

        if (!path.substring(1, path.length() - 1).contains("/")) {
            return DependencyFileRole.ROOT_BUILD;
        }

        return DependencyFileRole.MODULE_BUILD;
    }

}