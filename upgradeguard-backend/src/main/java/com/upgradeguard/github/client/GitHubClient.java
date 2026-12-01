
package com.upgradeguard.github.client;

import com.upgradeguard.github.dto.GitHubFileResponse;
import com.upgradeguard.github.dto.GitHubRepositoryResponse;
import com.upgradeguard.github.dto.GitHubTreeResponse;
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
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@Component
public class GitHubClient {

    private final HttpClient httpClient;
    private final JsonMapper jsonMapper;
    private final String githubToken;

    public GitHubClient(
            JsonMapper jsonMapper,
            @Value("${github.token}") String githubToken
    ) {
        this.httpClient = HttpClient.newHttpClient();
        this.jsonMapper = jsonMapper;
        this.githubToken = githubToken;
    }

    // Common method for creating authenticated GitHub requests
    private HttpRequest.Builder createRequest(
            String url,
            String acceptHeader
    ) {
        return HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + githubToken)
                .header("Accept", acceptHeader)
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET();
    }

    public GitHubRepositoryResponse getRepository(
            String owner,
            String repository
    ) throws IOException, InterruptedException {

        String url = "https://api.github.com/repos/"
                + owner + "/" + repository;

        HttpRequest request = createRequest(
                url,
                "application/vnd.github+json"
        ).build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IOException(
                    "GitHub API request failed with status: "
                            + response.statusCode()
                            + ". Response: " + response.body()
            );
        }

        return jsonMapper.readValue(
                response.body(),
                GitHubRepositoryResponse.class
        );
    }

    public List<GitHubFileResponse> getRepositoryContents(
            String owner,
            String repository
    ) throws IOException, InterruptedException {

        String url = "https://api.github.com/repos/"
                + owner + "/" + repository + "/contents/";

        HttpRequest request = createRequest(
                url,
                "application/vnd.github+json"
        ).build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IOException(
                    "GitHub API request failed with status: "
                            + response.statusCode()
                            + ". Response: " + response.body()
            );
        }

        GitHubFileResponse[] files = jsonMapper.readValue(
                response.body(),
                GitHubFileResponse[].class
        );

        return List.of(files);
    }

    public GitHubTreeResponse getRepositoryTree(
            String owner,
            String repository
    ) throws IOException, InterruptedException {

        GitHubRepositoryResponse repositoryDetails =
                getRepository(owner, repository);

        String branch = repositoryDetails.defaultBranch();

        String encodedBranch = URLEncoder.encode(
                branch,
                StandardCharsets.UTF_8
        );

        String url = "https://api.github.com/repos/"
                + owner + "/"
                + repository
                + "/git/trees/"
                + encodedBranch
                + "?recursive=1";

        HttpRequest request = createRequest(
                url,
                "application/vnd.github+json"
        ).build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IOException(
                    "GitHub API returned status: "
                            + response.statusCode()
                            + ". Response: " + response.body()
            );
        }

        return jsonMapper.readValue(
                response.body(),
                GitHubTreeResponse.class
        );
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

        String url = "https://api.github.com/repos/"
                + owner + "/"
                + repository
                + "/contents/"
                + encodedPath
                + "?ref=" + encodedBranch;

        HttpRequest request = createRequest(
                url,
                "application/vnd.github.raw+json"
        ).build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IOException(
                    "Unable to fetch file content. GitHub API status: "
                            + response.statusCode()
                            + ". Response: " + response.body()
            );
        }

        return response.body();
    }
}
