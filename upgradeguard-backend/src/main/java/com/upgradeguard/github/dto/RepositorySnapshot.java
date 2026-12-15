package com.upgradeguard.github.dto;

public record RepositorySnapshot(
        String owner,
        String repository,
        String defaultBranch,
        String commitSha,
        String rootTreeSha
) {
}