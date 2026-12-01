package com.upgradeguard.github.dto;

import java.util.List;

public record GitHubTreeResponse(
        String sha,
        String url,
        List<GitHubTreeItemResponse> tree,
        boolean truncated
) {
}