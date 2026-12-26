
package com.upgradeguard.dependency.discovery;

import com.upgradeguard.dependency.gradle.GradleDependencyParser;
import com.upgradeguard.github.dto.GitHubTreeResponse;
import com.upgradeguard.github.dto.RepositorySnapshot;
import com.upgradeguard.github.service.GitHubService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Service
public class DependencyDiscoveryService {

    private static final Logger log =
            LoggerFactory.getLogger(DependencyDiscoveryService.class);

    private final GitHubService gitHubService;
    private final DependencyFileDetector dependencyFileDetector;
    private final MavenEffectiveModelBuilder mavenEffectiveModelBuilder;
    private final GradleDependencyParser gradleDependencyParser;
    private final MavenProfileDiscovery mavenProfileDiscovery;

    public DependencyDiscoveryService(
            GitHubService gitHubService,
            DependencyFileDetector dependencyFileDetector,
            MavenEffectiveModelBuilder mavenEffectiveModelBuilder,
            GradleDependencyParser gradleDependencyParser
    ) {
        this(
                gitHubService,
                dependencyFileDetector,
                mavenEffectiveModelBuilder,
                gradleDependencyParser,
                new MavenProfileDiscovery()
        );
    }

    @Autowired
    public DependencyDiscoveryService(
            GitHubService gitHubService,
            DependencyFileDetector dependencyFileDetector,
            MavenEffectiveModelBuilder mavenEffectiveModelBuilder,
            GradleDependencyParser gradleDependencyParser,
            MavenProfileDiscovery mavenProfileDiscovery
    ) {
        this.gitHubService = gitHubService;
        this.dependencyFileDetector = dependencyFileDetector;
        this.mavenEffectiveModelBuilder = mavenEffectiveModelBuilder;
        this.gradleDependencyParser = gradleDependencyParser;
        this.mavenProfileDiscovery = mavenProfileDiscovery;
    }

    public List<DetectedDependencyFile> discover(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        RepositorySnapshot snapshot =
                gitHubService.getRepositorySnapshot(repositoryUrl);

        return discover(snapshot);
    }

    public List<DetectedDependencyFile> discover(
            RepositorySnapshot snapshot
    ) throws IOException, InterruptedException {

        long start = System.nanoTime();

        log.info("Starting repository tree retrieval");

        GitHubTreeResponse repositoryTree =
                gitHubService.getRepositoryTree(snapshot);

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

        RepositorySnapshot snapshot =
                gitHubService.getRepositorySnapshot(repositoryUrl);

        List<DetectedDependencyFile> detectedFiles =
                discover(snapshot);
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
        log.info(
                "Excluded documentation: {}",
                detectedFiles.stream()
                        .filter(file ->
                                file.role() == DependencyFileRole.DOCUMENTATION)
                        .count()
        );
        List<DetectedDependencyFile> relevantFiles =
                detectedFiles.stream()
                        .filter(file ->
                                file.role() == DependencyFileRole.ROOT_BUILD
                                        || file.role() == DependencyFileRole.MODULE_BUILD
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
                        snapshot,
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

    public List<MavenProfileDefinition> discoverProfiles(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        List<BuildFileContent> buildFiles =
                discoverBuildFiles(repositoryUrl);

        return mavenProfileDiscovery.discover(buildFiles);
    }

    public DependencyDiscoveryResult parseDependencies(
            String repositoryUrl
    ) throws IOException, InterruptedException {
        return parseDependencies(repositoryUrl, null);
    }

    public DependencyDiscoveryResult parseDependencies(
            String repositoryUrl,
            MavenBuildContext context
    ) throws IOException, InterruptedException {

        List<BuildFileContent> buildFiles =
                discoverBuildFiles(repositoryUrl);

        return parseDependencies(buildFiles, context);
    }

    public DependencyDiscoveryResult parseDependencies(
            List<BuildFileContent> buildFiles,
            MavenBuildContext context
    ) throws IOException {

        // Parse Maven dependencies.
        DependencyDiscoveryResult mavenResult =
                mavenEffectiveModelBuilder.buildWithDiagnostics(
                        buildFiles,
                        context
                );

        List<DependencyDeclaration> allDependencies =
                new ArrayList<>(mavenResult.dependencies());

        List<DiscoveryDiagnostic> allDiagnostics =
                new ArrayList<>(mavenResult.diagnostics());

        // Parse Gradle dependencies.
        for (BuildFileContent buildFile : buildFiles) {

            if (buildFile.buildTool() == BuildTool.GRADLE
                    || buildFile.buildTool() == BuildTool.GRADLE_KOTLIN) {

                List<DependencyDeclaration> gradleDependencies =
                        gradleDependencyParser.parse(buildFile);

                allDependencies.addAll(gradleDependencies);
            }
        }

        return new DependencyDiscoveryResult(
                List.copyOf(allDependencies),
                List.copyOf(allDiagnostics),
                mavenResult.managedDependencies(),
                mavenResult.importedBoms()
        );
    }

    private long elapsedMs(long startTime) {
        return (System.nanoTime() - startTime) / 1_000_000;
    }
}
