package com.upgradeguard.dependency.discovery;

import com.upgradeguard.github.dto.GitHubTreeResponse;
import com.upgradeguard.github.service.GitHubService;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Service
public class DependencyDiscoveryService {

    private final GitHubService gitHubService;
    private final DependencyFileDetector dependencyFileDetector;
    private final MavenPomParser mavenPomParser;

    public DependencyDiscoveryService(
            GitHubService gitHubService,
            DependencyFileDetector dependencyFileDetector,
            MavenPomParser mavenPomParser
    ) {
        this.gitHubService = gitHubService;
        this.dependencyFileDetector = dependencyFileDetector;
        this.mavenPomParser = mavenPomParser;
    }

    public List<DetectedDependencyFile> discover(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        GitHubTreeResponse repositoryTree =
                gitHubService.getRepositoryTree(repositoryUrl);

        if (repositoryTree.truncated()) {
            throw new IOException(
                    "Repository tree is incomplete. GitHub truncated the response."
            );
        }

        return dependencyFileDetector.detect(
                repositoryTree.tree()
        );
    }

    public List<BuildFileContent> discoverBuildFiles(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        List<DetectedDependencyFile> detectedFiles =
                discover(repositoryUrl);

        List<DetectedDependencyFile> relevantFiles =
                detectedFiles.stream()
                        .filter(file ->
                                file.role() == DependencyFileRole.ROOT_BUILD
                                        || file.role() == DependencyFileRole.MODULE_BUILD
                        )
                        .toList();

        return gitHubService.getRepositoryBuildFileContents(
                repositoryUrl,
                relevantFiles
        );
    }
    public List<DependencyDeclaration> parseDependencies(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        List<BuildFileContent> buildFiles =
                discoverBuildFiles(repositoryUrl);

        List<DependencyDeclaration> allDependencies =
                new ArrayList<>();

        for (BuildFileContent buildFile : buildFiles) {

            if (buildFile.buildTool() != BuildTool.MAVEN) {
                continue;
            }

            List<DependencyDeclaration> dependencies =
                    mavenPomParser.parse(
                            buildFile.content(),
                            buildFile.filePath()
                    );

            allDependencies.addAll(dependencies);
        }

        return allDependencies;
    }
}