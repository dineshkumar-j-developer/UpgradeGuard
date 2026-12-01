
package com.upgradeguard.dependency.discovery;

import com.upgradeguard.github.dto.GitHubTreeResponse;
import com.upgradeguard.github.service.GitHubService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;

@Service
public class DependencyDiscoveryService {

    private static final Logger log =
            LoggerFactory.getLogger(DependencyDiscoveryService.class);

    private final GitHubService gitHubService;
    private final DependencyFileDetector dependencyFileDetector;
    private final MavenEffectiveModelBuilder mavenEffectiveModelBuilder;

    public DependencyDiscoveryService(
            GitHubService gitHubService,
            DependencyFileDetector dependencyFileDetector,
            MavenEffectiveModelBuilder mavenEffectiveModelBuilder
    ) {
        this.gitHubService = gitHubService;
        this.dependencyFileDetector = dependencyFileDetector;
        this.mavenEffectiveModelBuilder = mavenEffectiveModelBuilder;
    }

    public List<DetectedDependencyFile> discover(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        long start = System.nanoTime();

        log.info("Starting repository tree retrieval");

        GitHubTreeResponse repositoryTree =
                gitHubService.getRepositoryTree(repositoryUrl);

        log.info(
                "Repository tree retrieved in {} ms",
                elapsedMs(start)
        );

        if (repositoryTree.truncated()) {
            throw new IOException(
                    "Repository tree is incomplete. GitHub truncated the response."
            );
        }

        long detectionStart = System.nanoTime();

        log.info("Starting dependency file detection");

        List<DetectedDependencyFile> detectedFiles =
                dependencyFileDetector.detect(repositoryTree.tree());

        log.info(
                "Dependency file detection completed in {} ms. Files detected: {}",
                elapsedMs(detectionStart),
                detectedFiles.size()
        );

        return detectedFiles;
    }

    public List<BuildFileContent> discoverBuildFiles(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        long totalStart = System.nanoTime();

        log.info("Starting build file discovery");

        List<DetectedDependencyFile> detectedFiles =
                discover(repositoryUrl);
        log.info(
                "Detected Maven files: {}",
                detectedFiles.stream()
                        .filter(file -> file.buildTool() == BuildTool.MAVEN)
                        .count()
        );

        log.info(
                "Detected Gradle files: {}",
                detectedFiles.stream()
                        .filter(file -> file.buildTool() != BuildTool.MAVEN)
                        .count()
        );

        log.info(
                "Excluded test fixtures: {}",
                detectedFiles.stream()
                        .filter(file -> file.role() == DependencyFileRole.TEST_FIXTURE)
                        .count()
        );

        log.info(
                "Excluded examples: {}",
                detectedFiles.stream()
                        .filter(file -> file.role() == DependencyFileRole.EXAMPLE_PROJECT)
                        .count()
        );
        List<DetectedDependencyFile> relevantFiles =
                detectedFiles.stream()
                        .filter(file ->
                                file.buildTool() == BuildTool.MAVEN
                                        && (file.role() == DependencyFileRole.ROOT_BUILD
                                        || file.role() == DependencyFileRole.MODULE_BUILD)
                                        && !file.filePath().equals(
                                        "build-plugin/spring-boot-maven-plugin/src/intTest/projects/aot-module-info/pom.xml"
                                )
                        )
                        .toList();

        log.info(
                "Relevant build files identified: {}",
                relevantFiles.size()
        );

        long downloadStart = System.nanoTime();

        log.info("Starting build file content retrieval");

        List<BuildFileContent> buildFiles =
                gitHubService.getRepositoryBuildFileContents(
                        repositoryUrl,
                        relevantFiles
                );

        log.info(
                "Build file content retrieval completed in {} ms. Files downloaded: {}",
                elapsedMs(downloadStart),
                buildFiles.size()
        );

        log.info(
                "Build file discovery completed in {} ms",
                elapsedMs(totalStart)
        );

        return buildFiles;
    }

    public DependencyDiscoveryResult parseDependencies(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        long totalStart = System.nanoTime();

        log.info("Starting dependency discovery pipeline");

        List<BuildFileContent> buildFiles =
                discoverBuildFiles(repositoryUrl);

        log.info(
                "Starting Maven effective model building for {} build files",
                buildFiles.size()
        );

        long modelStart = System.nanoTime();

        DependencyDiscoveryResult result =
                mavenEffectiveModelBuilder.buildWithDiagnostics(
                        buildFiles
                );

        log.info(
                "Maven model building completed in {} ms",
                elapsedMs(modelStart)
        );

        log.info(
                "Discovery completed. Dependencies: {}, Diagnostics: {}, Total time: {} ms",
                result.dependencies().size(),
                result.diagnostics().size(),
                elapsedMs(totalStart)
        );

        return result;
    }

    private long elapsedMs(long startTime) {
        return (System.nanoTime() - startTime) / 1_000_000;
    }
}
