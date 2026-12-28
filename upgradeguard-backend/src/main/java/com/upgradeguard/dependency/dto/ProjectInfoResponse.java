package com.upgradeguard.dependency.dto;

public record ProjectInfoResponse(
        String repositoryUrl,
        String commitSha
) {
}
