
package com.upgradeguard.github.client;

import com.upgradeguard.github.dto.GitHubTreeResponse;
import tools.jackson.databind.json.JsonMapper;
import com.upgradeguard.github.dto.GitHubRepositoryResponse;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import com.upgradeguard.github.dto.GitHubFileResponse;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@Component
public class GitHubClient {

    private final HttpClient httpClient;
    private final JsonMapper jsonMapper;

    public GitHubClient(JsonMapper jsonMapper) {
        this.httpClient = HttpClient.newHttpClient();
        this.jsonMapper = jsonMapper;
    }

    public GitHubRepositoryResponse getRepository(
            String owner,
            String repository
    ) throws IOException, InterruptedException {

        String url = "https://api.github.com/repos/"
                + owner + "/" + repository;

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IOException(
                    "GitHub API request failed with status: "
                            + response.statusCode()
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

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IOException(
                    "GitHub API request failed with status: "
                            + response.statusCode()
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

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IOException(
                    "GitHub API returned status: "
                            + response.statusCode()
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

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Accept", "application/vnd.github.raw+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IOException(
                    "Unable to fetch file content. GitHub API status: "
                            + response.statusCode()
            );
        }

        return response.body();
    }

}
