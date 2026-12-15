
package com.upgradeguard.github.dto;

public record GitHubCommitResponse(
        String sha,
        CommitDetails commit
) {

    public record CommitDetails(
            TreeDetails tree
    ) {
    }

    public record TreeDetails(
            String sha
    ) {
    }
}
