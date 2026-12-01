
package com.upgradeguard.github.service;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.DetectedDependencyFile;
import com.upgradeguard.github.dto.GitHubTreeResponse;
import com.upgradeguard.github.client.GitHubClient;
import com.upgradeguard.github.dto.GitHubFileResponse;
import com.upgradeguard.github.dto.GitHubRepositoryResponse;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

@Service
public class GitHubService {

    private final GitHubClient gitHubClient;

    public GitHubService(GitHubClient gitHubClient) {
        this.gitHubClient = gitHubClient;
    }

    public GitHubRepositoryResponse getRepositoryDetails(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        URI uri = URI.create(repositoryUrl);

        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !"github.com".equalsIgnoreCase(uri.getHost())) {
            throw new IllegalArgumentException(
                    "Invalid GitHub repository URL."
            );
        }

        String[] parts = uri.getPath()
                .replaceAll("^/|/$", "")
                .split("/");

        if (parts.length != 2
                || parts[0].isBlank()
                || parts[1].isBlank()) {
            throw new IllegalArgumentException(
                    "Invalid GitHub repository URL."
            );
        }

        String owner = parts[0];
        String repository = parts[1];

        return gitHubClient.getRepository(owner, repository);
    }


    public List<GitHubFileResponse> getRepositoryFiles(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        URI uri = URI.create(repositoryUrl);

        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !"github.com".equalsIgnoreCase(uri.getHost())) {
            throw new IllegalArgumentException(
                    "Invalid GitHub repository URL."
            );
        }

        String[] parts = uri.getPath()
                .replaceAll("^/|/$", "")
                .split("/");

        if (parts.length != 2
                || parts[0].isBlank()
                || parts[1].isBlank()) {
            throw new IllegalArgumentException(
                    "Invalid GitHub repository URL."
            );
        }

        return gitHubClient.getRepositoryContents(
                parts[0],
                parts[1]
        );
    }

    public GitHubTreeResponse getRepositoryTree(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        String[] repositoryDetails = extractRepositoryDetails(repositoryUrl);

        String owner = repositoryDetails[0];
        String repository = repositoryDetails[1];

        return gitHubClient.getRepositoryTree(owner, repository);
    }

    private String[] extractRepositoryDetails(String repositoryUrl) {

        URI uri = URI.create(repositoryUrl);

        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !"github.com".equalsIgnoreCase(uri.getHost())
                || uri.getUserInfo() != null
                || uri.getPort() != -1
                || uri.getQuery() != null
                || uri.getFragment() != null) {

            throw new IllegalArgumentException("Invalid GitHub repository URL");
        }

        String path = uri.getPath();

        if (path == null) {
            throw new IllegalArgumentException("Invalid GitHub repository URL");
        }

        String[] parts = path.replaceAll("^/|/$", "").split("/");

        if (parts.length != 2
                || parts[0].isBlank()
                || parts[1].isBlank()) {

            throw new IllegalArgumentException("Invalid GitHub repository URL");
        }

        return parts;
    }

    public String getRepositoryFileContent(
            String repositoryUrl,
            String branch,
            String filePath
    ) throws IOException, InterruptedException {

        String[] repositoryDetails =
                extractRepositoryDetails(repositoryUrl);

        String owner = repositoryDetails[0];
        String repository = repositoryDetails[1];

        return gitHubClient.getRepositoryFileContent(
                owner,
                repository,
                branch,
                filePath
        );
    }


    public List<BuildFileContent> getRepositoryBuildFileContents(
            String repositoryUrl,
            List<DetectedDependencyFile> detectedFiles
    ) throws IOException, InterruptedException {

        String[] repositoryDetails =
                extractRepositoryDetails(repositoryUrl);

        String owner = repositoryDetails[0];
        String repository = repositoryDetails[1];

        GitHubRepositoryResponse repositoryDetailsResponse =
                gitHubClient.getRepository(owner, repository);

        String defaultBranch =
                repositoryDetailsResponse.defaultBranch();

        List<Callable<BuildFileContent>> tasks =
                detectedFiles.stream()
                        .<Callable<BuildFileContent>>map(file -> () -> {

                            String content =
                                    gitHubClient.getRepositoryFileContent(
                                            owner,
                                            repository,
                                            defaultBranch,
                                            file.filePath()
                                    );

                            return new BuildFileContent(
                                    file.fileName(),
                                    file.filePath(),
                                    file.buildTool(),
                                    file.role(),
                                    content
                            );
                        })
                        .toList();

        List<BuildFileContent> buildFileContents =
                new ArrayList<>();

        try (ExecutorService executor =
                     Executors.newFixedThreadPool(6)) {

            List<Future<BuildFileContent>> futures =
                    executor.invokeAll(tasks);

            for (Future<BuildFileContent> future : futures) {

                try {
                    buildFileContents.add(future.get());

                } catch (ExecutionException e) {

                    Throwable cause = e.getCause();

                    if (cause instanceof IOException ioException) {
                        throw ioException;
                    }

                    if (cause instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedException(
                                "Build file download was interrupted."
                        );
                    }

                    throw new IOException(
                            "Failed to download a repository build file.",
                            cause
                    );
                }
            }
        }

        return buildFileContents;
    }


}
