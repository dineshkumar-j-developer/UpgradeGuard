
package com.upgradeguard.github.client;

import com.upgradeguard.github.dto.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.time.Instant;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
@Component
public class GitHubClient {

    private record TreeDirectory(
            String sha,
            String path,
            int depth
    ) {
    }

    private record SubtreeResult(
            String path,
            int depth,
            GitHubTreeResponse tree,
            int responseBytes
    ) {
    }

    public static final int DEFAULT_MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    public static final int DEFAULT_MAX_TREE_ITEMS = 20_000;
    public static final int DEFAULT_MAX_TREE_DIRECTORIES = 2_000;
    public static final int DEFAULT_MAX_TREE_DEPTH = 32;
    public static final long DEFAULT_MAX_TOTAL_TREE_BYTES = 16L * 1024 * 1024;
    public static final long DEFAULT_MAX_TREE_DURATION_SECONDS = 30L;

    private final HttpClient httpClient;
    private final JsonMapper jsonMapper;
    private final String githubToken;
    private final String apiBaseUrl;
    private final String oauthBaseUrl;
    private final int maxResponseBytes;
    private final int maxTreeItems;
    private final int maxTreeDirectories;
    private final int maxTreeDepth;
    private final long maxTotalTreeBytes;
    private final long maxTreeDurationSeconds;
    private static final Logger log =
            LoggerFactory.getLogger(GitHubClient.class);

    public GitHubClient(
            JsonMapper jsonMapper,
            @Value("${github.token:}") String githubToken
    ) {
        this(jsonMapper, githubToken, "https://api.github.com", "https://github.com");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GitHubClient(
            JsonMapper jsonMapper,
            @Value("${github.token:}") String githubToken,
            @Value("${upgradeguard.github.api-base-url:https://api.github.com}") String apiBaseUrl,
            @Value("${upgradeguard.github.oauth-base-url:https://github.com}") String oauthBaseUrl
    ) {
        this(
                jsonMapper, githubToken, apiBaseUrl, oauthBaseUrl,
                DEFAULT_MAX_RESPONSE_BYTES, DEFAULT_MAX_TREE_ITEMS,
                DEFAULT_MAX_TREE_DIRECTORIES, DEFAULT_MAX_TREE_DEPTH,
                DEFAULT_MAX_TOTAL_TREE_BYTES, DEFAULT_MAX_TREE_DURATION_SECONDS
        );
    }

    public GitHubClient(
            JsonMapper jsonMapper,
            String githubToken,
            String apiBaseUrl,
            String oauthBaseUrl,
            int maxResponseBytes,
            int maxTreeItems,
            int maxTreeDirectories,
            int maxTreeDepth,
            long maxTotalTreeBytes,
            long maxTreeDurationSeconds
    ) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        this.jsonMapper = jsonMapper;
        this.githubToken = githubToken;
        this.apiBaseUrl = apiBaseUrl.endsWith("/") ? apiBaseUrl.substring(0, apiBaseUrl.length() - 1) : apiBaseUrl;
        this.oauthBaseUrl = oauthBaseUrl.endsWith("/") ? oauthBaseUrl.substring(0, oauthBaseUrl.length() - 1) : oauthBaseUrl;
        this.maxResponseBytes = maxResponseBytes;
        this.maxTreeItems = maxTreeItems;
        this.maxTreeDirectories = maxTreeDirectories;
        this.maxTreeDepth = maxTreeDepth;
        this.maxTotalTreeBytes = maxTotalTreeBytes;
        this.maxTreeDurationSeconds = maxTreeDurationSeconds;
    }

    // Common method for creating GitHub requests (omits Authorization header when token is blank)
    private HttpRequest.Builder createRequest(
            String url,
            String acceptHeader
    ) {
        return createRequest(url, acceptHeader, githubToken);
    }

    private HttpRequest.Builder createRequest(
            String url,
            String acceptHeader,
            String token
    ) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", acceptHeader)
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET();
        if (token != null && !token.isBlank()) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    public GitHubRepositoryResponse getRepository(
            String owner,
            String repository
    ) throws IOException, InterruptedException {
        return getRepositoryWithToken(owner, repository, githubToken);
    }

    public GitHubRepositoryResponse getRepositoryWithToken(
            String owner,
            String repository,
            String token
    ) throws IOException, InterruptedException {

        String url = apiBaseUrl + "/repos/"
                + owner + "/" + repository;

        HttpRequest request = createRequest(
                url,
                "application/vnd.github+json",
                token
        ).build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        checkGitHubResponse(response, "repository lookup");

        return jsonMapper.readValue(
                response.body(),
                GitHubRepositoryResponse.class
        );
    }

    public OAuthTokenPayload exchangeOAuthCode(
            String clientId,
            String clientSecret,
            String code
    ) throws IOException, InterruptedException {
        String body = jsonMapper.writeValueAsString(Map.of(
                "client_id", clientId,
                "client_secret", clientSecret,
                "code", code
        ));
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(oauthBaseUrl + "/login/oauth/access_token"))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        checkGitHubResponse(response, "GitHub OAuth code exchange");
        return jsonMapper.readValue(response.body(), OAuthTokenPayload.class);
    }

    public UserInstallationsPayload getUserInstallations(
            String userAccessToken
    ) throws IOException, InterruptedException {
        HttpRequest request = createRequest(
                apiBaseUrl + "/user/installations",
                "application/vnd.github+json",
                userAccessToken
        ).build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        checkGitHubResponse(response, "user installations lookup");
        return jsonMapper.readValue(response.body(), UserInstallationsPayload.class);
    }

    public InstallationTokenPayload createScopedInstallationToken(
            String appJwt,
            long installationId,
            String repositoryName
    ) throws IOException, InterruptedException {
        String body = jsonMapper.writeValueAsString(Map.of(
                "repositories", List.of(repositoryName),
                "permissions", Map.of("contents", "read", "metadata", "read")
        ));
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(apiBaseUrl + "/app/installations/" + installationId + "/access_tokens"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + appJwt)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        checkGitHubResponse(response, "installation access token creation");
        return jsonMapper.readValue(response.body(), InstallationTokenPayload.class);
    }

    public record OAuthTokenPayload(
            String access_token,
            String refresh_token,
            Long expires_in
    ) {
    }

    public record UserInstallationsPayload(
            List<InstallationItem> installations
    ) {
        public record InstallationItem(
                long id,
                AccountItem account
        ) {
            public record AccountItem(String login, String type) {
            }
        }
    }

    public record InstallationTokenPayload(
            String token,
            String expires_at
    ) {
    }

    public List<GitHubFileResponse> getRepositoryContents(
            String owner,
            String repository
    ) throws IOException, InterruptedException {

        String url = apiBaseUrl + "/repos/"
                + owner + "/" + repository + "/contents/";

        HttpRequest request = createRequest(
                url,
                "application/vnd.github+json"
        ).build();

        BoundedResponseReader.BoundedHttpResponse response = BoundedResponseReader.sendBounded(
                httpClient,
                request,
                maxResponseBytes,
                "repository contents retrieval"
        );

        checkGitHubResponse(response, "repository contents retrieval");

        GitHubFileResponse[] files = jsonMapper.readValue(
                response.body(),
                GitHubFileResponse[].class
        );

        return List.of(files);
    }

    public GitHubTreeResponse getRepositoryTree(
           RepositorySnapshot snapshot
    ) throws IOException, InterruptedException {




        String owner = snapshot.owner();
        String repository = snapshot.repository();
        String commitSha = snapshot.commitSha();
        String rootTreeSha = snapshot.rootTreeSha();

        String cacheKey = (
                owner + "/" + repository + "/" + commitSha
        ).toLowerCase(Locale.ROOT);

        GitHubTreeResponse cachedTree = getCachedTree(cacheKey);

        if (cachedTree != null) {
            return cachedTree;
        }

        String url = apiBaseUrl + "/repos/"
                + owner + "/"
                + repository
                + "/git/trees/"
                + rootTreeSha;

        Instant deadline = Instant.now().plusSeconds(maxTreeDurationSeconds);
        long[] totalBytes = {0L};
        int[] totalDirectories = {0};

        TreeFetchResult rootFetch = fetchTreeBounded(url);
        totalBytes[0] += rootFetch.responseBytes();
        if (totalBytes[0] > maxTotalTreeBytes) {
            throw new IOException("Aggregate GitHub tree response size exceeded limit (" + maxTotalTreeBytes + " bytes).");
        }
        GitHubTreeResponse rootTree = rootFetch.tree();

        List<GitHubTreeItemResponse> allItems =
                new ArrayList<>();

        Queue<TreeDirectory> pendingDirectories =
                new ArrayDeque<>();

        processTreeItems(
                rootTree,
                "",
                0,
                allItems,
                pendingDirectories,
                totalDirectories
        );

        ExecutorService executor =
                Executors.newFixedThreadPool(5);

        Set<String> processedDirectories =
                new HashSet<>();

        try {
            while (!pendingDirectories.isEmpty()) {
                if (Instant.now().isAfter(deadline)) {
                    throw new IOException("GitHub repository tree traversal exceeded time budget (" + maxTreeDurationSeconds + "s).");
                }

                List<TreeDirectory> batch =
                        new ArrayList<>();

                while (!pendingDirectories.isEmpty()
                        && batch.size() < 5) {

                    TreeDirectory directory =
                            pendingDirectories.poll();

                    String directoryKey =
                            directory.path() + ":" + directory.sha();

                    if (processedDirectories.add(directoryKey)) {
                        batch.add(directory);
                    }
                }

                if (batch.isEmpty()) {
                    continue;
                }

                List<Callable<SubtreeResult>> tasks =
                        new ArrayList<>();

                for (TreeDirectory directory : batch) {

                    String subtreeUrl =
                            apiBaseUrl + "/repos/"
                                    + owner + "/"
                                    + repository
                                    + "/git/trees/"
                                    + directory.sha();

                    tasks.add(() -> {
                        TreeFetchResult fetched = fetchTreeBounded(subtreeUrl);
                        return new SubtreeResult(
                                directory.path(),
                                directory.depth(),
                                fetched.tree(),
                                fetched.responseBytes()
                        );
                    });
                }

                List<Future<SubtreeResult>> futures =
                        executor.invokeAll(tasks);

                for (Future<SubtreeResult> future : futures) {

                    try {
                        SubtreeResult result = future.get();
                        totalBytes[0] += result.responseBytes();
                        if (totalBytes[0] > maxTotalTreeBytes) {
                            throw new IOException(
                                    "Aggregate GitHub tree response size exceeded limit (" + maxTotalTreeBytes + " bytes)."
                            );
                        }

                        processTreeItems(
                                result.tree(),
                                result.path(),
                                result.depth(),
                                allItems,
                                pendingDirectories,
                                totalDirectories
                        );

                    } catch (ExecutionException e) {

                        Throwable cause = e.getCause();

                        if (cause instanceof IOException ioException) {
                            throw ioException;
                        }

                        if (cause instanceof InterruptedException) {
                            Thread.currentThread().interrupt();

                            throw new IOException(
                                    "GitHub tree retrieval was interrupted",
                                    cause
                            );
                        }

                        throw new IOException(
                                "Failed to retrieve GitHub subtree",
                                cause
                        );
                    }
                }
            }

        } finally {
            executor.shutdownNow();
        }

        log.info(
                "Repository tree retrieval completed. Total items: {}",
                allItems.size()
        );

        GitHubTreeResponse result = new GitHubTreeResponse(
                rootTree.sha(),
                rootTree.url(),
                allItems,
                false
        );

        cacheTree(cacheKey, result);

        return result;
    }

    public String getRepositoryFileContent(
            String owner,
            String repository,
            String branch,
            String filePath
    ) throws IOException, InterruptedException {

        String encodedPath = Arrays.stream(filePath.split("/"))
                .map(segment -> URLEncoder.encode(
                        segment,
                        StandardCharsets.UTF_8
                ).replace("+", "%20"))
                .collect(Collectors.joining("/"));

        String encodedBranch = URLEncoder.encode(
                branch,
                StandardCharsets.UTF_8
        );

        String url = apiBaseUrl + "/repos/"
                + owner + "/"
                + repository
                + "/contents/"
                + encodedPath
                + "?ref=" + encodedBranch;

        HttpRequest request = createRequest(
                url,
                "application/vnd.github.raw+json"
        ).build();

        BoundedResponseReader.BoundedHttpResponse response = BoundedResponseReader.sendBounded(
                httpClient,
                request,
                maxResponseBytes,
                "file content retrieval"
        );

        checkGitHubResponse(response, "file content retrieval");

        return response.body();
    }

    private record TreeFetchResult(GitHubTreeResponse tree, int responseBytes) {
    }

    private TreeFetchResult fetchTreeBounded(
            String url
    ) throws IOException, InterruptedException {

        long startTime = System.currentTimeMillis();

        log.info("Fetching GitHub tree: {}", url);

        HttpRequest request = createRequest(
                url,
                "application/vnd.github+json"
        ).build();

        BoundedResponseReader.BoundedHttpResponse response = BoundedResponseReader.sendBounded(
                httpClient,
                request,
                maxResponseBytes,
                "repository tree retrieval"
        );
        log.info(
                "GitHub tree fetched in {} ms. Status: {} bytes: {}",
                System.currentTimeMillis() - startTime,
                response.statusCode(),
                response.byteLength()
        );
        checkGitHubResponse(response, "repository tree retrieval");

        GitHubTreeResponse tree = jsonMapper.readValue(
                response.body(),
                GitHubTreeResponse.class
        );

        if (tree.truncated()) {
            throw new IOException(
                    "GitHub returned a truncated non-recursive tree."
            );
        }

        return new TreeFetchResult(tree, response.byteLength());
    }


    public GitHubTreeResponse getRepositoryTree(
            String owner,
            String repository
    ) throws IOException, InterruptedException {

        RepositorySnapshot snapshot =
                getRepositorySnapshot(owner, repository);

        return getRepositoryTree(snapshot);
    }

    private void processTreeItems(
            GitHubTreeResponse currentTree,
            String parentPath,
            int currentDepth,
            List<GitHubTreeItemResponse> allItems,
            Queue<TreeDirectory> pendingDirectories,
            int[] totalDirectories
    ) throws IOException {

        for (GitHubTreeItemResponse item : currentTree.tree()) {
            if (allItems.size() >= maxTreeItems) {
                throw new IOException(
                        "GitHub repository tree exceeded max allowed items (" + maxTreeItems + ")."
                );
            }

            String fullPath = parentPath.isEmpty()
                    ? item.path()
                    : parentPath + "/" + item.path();

            GitHubTreeItemResponse fullItem =
                    new GitHubTreeItemResponse(
                            fullPath,
                            item.type(),
                            item.sha(),
                            item.size(),
                            item.url()
                    );

            allItems.add(fullItem);

            if ("tree".equals(item.type())) {
                int nextDepth = currentDepth + 1;
                if (nextDepth > maxTreeDepth) {
                    throw new IOException(
                            "GitHub repository tree exceeded max depth (" + maxTreeDepth + ")."
                    );
                }
                totalDirectories[0]++;
                if (totalDirectories[0] > maxTreeDirectories) {
                    throw new IOException(
                            "GitHub repository tree exceeded max directory count (" + maxTreeDirectories + ")."
                    );
                }
                pendingDirectories.add(
                        new TreeDirectory(
                                item.sha(),
                                fullPath,
                                nextDepth
                        )
                );
            }
        }
    }

    private void checkGitHubResponse(
            BoundedResponseReader.BoundedHttpResponse response,
            String operation
    ) throws IOException {
        checkGitHubResponseStatus(response.statusCode(), response.headers(), response.body(), operation);
    }

    private void checkGitHubResponse(
            HttpResponse<String> response,
            String operation
    ) throws IOException {
        checkGitHubResponseStatus(response.statusCode(), response.headers(), response.body(), operation);
    }

    private void checkGitHubResponseStatus(
            int status,
            java.net.http.HttpHeaders headers,
            String body,
            String operation
    ) throws IOException {

        if (status >= 200 && status < 300) {
            return;
        }

        String remaining = headers
                .firstValue("X-RateLimit-Remaining")
                .orElse("");

        String reset = headers
                .firstValue("X-RateLimit-Reset")
                .orElse("");

        String retryAfter = headers
                .firstValue("Retry-After")
                .orElse("");

        boolean primaryLimitExhausted =
                "0".equals(remaining)
                        && !reset.isBlank();

        boolean rateLimited =
                status == 429
                        || (status == 403 && primaryLimitExhausted);

        if (rateLimited) {

            Instant resetTime = null;

            if (!reset.isBlank()) {
                try {
                    resetTime = Instant.ofEpochSecond(
                            Long.parseLong(reset)
                    );
                } catch (NumberFormatException ignored) {
                    // Keep resetTime null if the header is invalid.
                }
            }

            long retrySeconds = -1;

            if (!retryAfter.isBlank()) {
                try {
                    retrySeconds = Long.parseLong(retryAfter);
                } catch (NumberFormatException ignored) {
                    // Retry-After was not a valid number.
                }
            }

            throw new GitHubRateLimitException(
                    "GitHub API rate limit reached during "
                            + operation
                            + ". Please retry later.",
                    resetTime,
                    retrySeconds
            );
        }

        throw new IOException(
                "GitHub API request failed during "
                        + operation
                        + ". Status: " + status
                        + ". Response: " + body
        );
    }

    private record CachedTree(
            GitHubTreeResponse tree,
            Instant cachedAt,
            Instant expiresAt
    ) {
    }

    private static final int MAX_CACHE_ENTRIES = 10;

    private static final Duration CACHE_TTL =
            Duration.ofMinutes(10);

    private final ConcurrentMap<String, CachedTree> treeCache =
            new ConcurrentHashMap<>();
    private GitHubTreeResponse getCachedTree(String cacheKey) {

        CachedTree cached = treeCache.get(cacheKey);

        if (cached == null) {
            return null;
        }

        if (Instant.now().isAfter(cached.expiresAt())) {
            treeCache.remove(cacheKey, cached);
            return null;
        }

        log.info("Repository tree cache hit: {}", cacheKey);

        return cached.tree();
    }
    private synchronized void cacheTree(
            String cacheKey,
            GitHubTreeResponse tree
    ) {

        Instant now = Instant.now();

        // Remove expired entries.
        treeCache.entrySet().removeIf(
                entry -> now.isAfter(entry.getValue().expiresAt())
        );

        // Evict the oldest entry if the cache is full.
        if (!treeCache.containsKey(cacheKey)
                && treeCache.size() >= MAX_CACHE_ENTRIES) {

            String oldestKey = treeCache.entrySet()
                    .stream()
                    .min((first, second) ->
                            first.getValue().cachedAt()
                                    .compareTo(second.getValue().cachedAt())
                    )
                    .map(Map.Entry::getKey)
                    .orElse(null);

            if (oldestKey != null) {
                treeCache.remove(oldestKey);
            }
        }

        GitHubTreeResponse immutableTree =
                new GitHubTreeResponse(
                        tree.sha(),
                        tree.url(),
                        List.copyOf(tree.tree()),
                        tree.truncated()
                );

        treeCache.put(
                cacheKey,
                new CachedTree(
                        immutableTree,
                        now,
                        now.plus(CACHE_TTL)
                )
        );

        log.info("Repository tree cached: {}", cacheKey);
    }


    public GitHubCommitResponse getLatestCommit(
            String owner,
            String repository,
            String branch
    ) throws IOException, InterruptedException {

        String encodedBranch = URLEncoder.encode(
                branch,
                StandardCharsets.UTF_8
        );

        String url = apiBaseUrl + "/repos/"
                + owner + "/"
                + repository
                + "/commits/"
                + encodedBranch;

        HttpRequest request = createRequest(
                url,
                "application/vnd.github+json"
        ).build();

        BoundedResponseReader.BoundedHttpResponse response = BoundedResponseReader.sendBounded(
                httpClient,
                request,
                maxResponseBytes,
                "latest commit retrieval"
        );

        checkGitHubResponse(response, "latest commit retrieval");

        return jsonMapper.readValue(
                response.body(),
                GitHubCommitResponse.class
        );
    }

    public RepositorySnapshot getRepositorySnapshot(
            String owner,
            String repository
    ) throws IOException, InterruptedException {

        GitHubRepositoryResponse repositoryDetails =
                getRepository(owner, repository);

        String defaultBranch =
                repositoryDetails.defaultBranch();

        GitHubCommitResponse latestCommit =
                getLatestCommit(
                        owner,
                        repository,
                        defaultBranch
                );

        return new RepositorySnapshot(
                owner,
                repository,
                defaultBranch,
                latestCommit.sha(),
                latestCommit.commit().tree().sha()
        );
    }


}




