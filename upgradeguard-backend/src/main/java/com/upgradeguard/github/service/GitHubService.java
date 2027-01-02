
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

import com.upgradeguard.github.dto.RepositorySnapshot;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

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
    public GitHubTreeResponse getRepositoryTree(
            RepositorySnapshot snapshot
    ) throws IOException, InterruptedException {

        return gitHubClient.getRepositoryTree(snapshot);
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


    public static final int DEFAULT_MAX_BUILD_FILES = 128;
    public static final long DEFAULT_MAX_TOTAL_BUILD_FILE_BYTES = 16L * 1024 * 1024;

    public List<BuildFileContent> getRepositoryBuildFileContents(
            RepositorySnapshot snapshot,
            List<DetectedDependencyFile> detectedFiles
    ) throws IOException, InterruptedException {
        if (detectedFiles.size() > DEFAULT_MAX_BUILD_FILES) {
            throw new IOException(
                    "Detected build file count (" + detectedFiles.size()
                            + ") exceeds maximum limit (" + DEFAULT_MAX_BUILD_FILES + ")."
            );
        }

        String owner = snapshot.owner();
        String repository = snapshot.repository();
        String commitSha = snapshot.commitSha();

        List<Callable<BuildFileContent>> tasks =
                detectedFiles.stream()
                        .<Callable<BuildFileContent>>map(file -> () -> {

                            String cacheKey = (
                                    owner + "/" + repository
                                            + "/" + commitSha
                                            + "/" + file.filePath()
                            ).toLowerCase(java.util.Locale.ROOT);

                            String content = getCachedBuildFile(cacheKey);

                            if (content == null) {
                                content = gitHubClient.getRepositoryFileContent(
                                        owner,
                                        repository,
                                        commitSha,
                                        file.filePath()
                                );

                                cacheBuildFile(cacheKey, content);
                            }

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
        long aggregateBytes = 0L;

        try (ExecutorService executor =
                     Executors.newFixedThreadPool(6)) {

            List<Future<BuildFileContent>> futures =
                    executor.invokeAll(tasks);

            for (Future<BuildFileContent> future : futures) {

                try {
                    BuildFileContent fileContent = future.get();
                    aggregateBytes += fileContent.content() == null
                            ? 0L
                            : fileContent.content().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                    if (aggregateBytes > DEFAULT_MAX_TOTAL_BUILD_FILE_BYTES) {
                        throw new IOException(
                                "Aggregate build file download size exceeded limit ("
                                        + DEFAULT_MAX_TOTAL_BUILD_FILE_BYTES + " bytes)."
                        );
                    }
                    buildFileContents.add(fileContent);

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

    private record CachedBuildFile(
            String content,
            Instant cachedAt,
            Instant expiresAt
    ) {
    }

    private static final int MAX_CACHE_ENTRIES = 100;

    private static final Duration CACHE_TTL =
            Duration.ofMinutes(10);

    private final ConcurrentMap<String, CachedBuildFile> buildFileCache =
            new ConcurrentHashMap<>();

    private String getCachedBuildFile(String cacheKey) {

        CachedBuildFile cached = buildFileCache.get(cacheKey);

        if (cached == null) {
            return null;
        }

        if (Instant.now().isAfter(cached.expiresAt())) {
            buildFileCache.remove(cacheKey, cached);
            return null;
        }

        return cached.content();
    }
    private synchronized void cacheBuildFile(
            String cacheKey,
            String content
    ) {

        Instant now = Instant.now();

        buildFileCache.entrySet().removeIf(
                entry -> now.isAfter(entry.getValue().expiresAt())
        );

        if (!buildFileCache.containsKey(cacheKey)
                && buildFileCache.size() >= MAX_CACHE_ENTRIES) {

            String oldestKey = buildFileCache.entrySet()
                    .stream()
                    .min((first, second) ->
                            first.getValue().cachedAt()
                                    .compareTo(second.getValue().cachedAt())
                    )
                    .map(Map.Entry::getKey)
                    .orElse(null);

            if (oldestKey != null) {
                buildFileCache.remove(oldestKey);
            }
        }

        buildFileCache.put(
                cacheKey,
                new CachedBuildFile(
                        content,
                        now,
                        now.plus(CACHE_TTL)
                )
        );
    }
    public RepositorySnapshot getRepositorySnapshot(
            String repositoryUrl
    ) throws IOException, InterruptedException {

        String[] repositoryDetails =
                extractRepositoryDetails(repositoryUrl);

        return gitHubClient.getRepositorySnapshot(
                repositoryDetails[0],
                repositoryDetails[1]
        );
    }
}
