
package com.upgradeguard.github.controller;

import com.upgradeguard.github.dto.GitHubRepositoryResponse;
import com.upgradeguard.github.service.GitHubService;
import com.upgradeguard.github.dto.GitHubFileResponse;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

@RestController
@RequestMapping("/api/github")
public class GitHubController {

    private final GitHubService gitHubService;

    public GitHubController(GitHubService gitHubService) {
        this.gitHubService = gitHubService;
    }

    @GetMapping("/repository")
    public ResponseEntity<GitHubRepositoryResponse> getRepositoryDetails(
            @RequestParam String url
    ) throws IOException, InterruptedException {

        GitHubRepositoryResponse response =
                gitHubService.getRepositoryDetails(url);

        return ResponseEntity.ok(response);
    }

    @GetMapping("/repository/files")
    public ResponseEntity<List<GitHubFileResponse>> getRepositoryFiles(
            @RequestParam String url
    ) throws IOException, InterruptedException {

        List<GitHubFileResponse> files =
                gitHubService.getRepositoryFiles(url);

        return ResponseEntity.ok(files);
    }

}
