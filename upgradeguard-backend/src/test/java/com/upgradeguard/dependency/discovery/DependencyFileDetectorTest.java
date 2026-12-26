package com.upgradeguard.dependency.discovery;

import com.upgradeguard.github.dto.GitHubTreeItemResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DependencyFileDetectorTest {

    private final DependencyFileDetector detector = new DependencyFileDetector();

    @Test
    void shouldClassifyBuildFilesByRoleIncludingIntTestFixtures() {
        List<GitHubTreeItemResponse> tree = List.of(
                new GitHubTreeItemResponse("pom.xml", "blob", "sha1", 100L, "url1"),
                new GitHubTreeItemResponse("core/pom.xml", "blob", "sha2", 100L, "url2"),
                new GitHubTreeItemResponse("build-plugin/spring-boot-maven-plugin/src/intTest/projects/aot-module-info/pom.xml", "blob", "sha3", 100L, "url3"),
                new GitHubTreeItemResponse("samples/demo/pom.xml", "blob", "sha4", 100L, "url4"),
                new GitHubTreeItemResponse("docs/guide/pom.xml", "blob", "sha5", 100L, "url5"),
                new GitHubTreeItemResponse(".github/workflows/pom.xml", "blob", "sha6", 100L, "url6")
        );

        List<DetectedDependencyFile> detected = detector.detect(tree);

        assertEquals(6, detected.size());
        assertEquals(DependencyFileRole.ROOT_BUILD, detected.get(0).role());
        assertEquals(DependencyFileRole.MODULE_BUILD, detected.get(1).role());
        assertEquals(DependencyFileRole.TEST_FIXTURE, detected.get(2).role());
        assertEquals(DependencyFileRole.EXAMPLE_PROJECT, detected.get(3).role());
        assertEquals(DependencyFileRole.DOCUMENTATION, detected.get(4).role());
        assertEquals(DependencyFileRole.BUILD_INFRASTRUCTURE, detected.get(5).role());
    }
}
