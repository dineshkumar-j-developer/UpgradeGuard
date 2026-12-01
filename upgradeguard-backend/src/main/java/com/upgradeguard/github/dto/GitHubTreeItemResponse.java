package com.upgradeguard.github.dto;

public record GitHubTreeItemResponse(
        String path,
        String type,
        String sha,
        Long size,
        String url
) {
}