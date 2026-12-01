package com.upgradeguard.github.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record GitHubRepositoryResponse(

        String name,

        @JsonProperty("full_name")
        String fullName,

        String description,

        @JsonProperty("html_url")
        String htmlUrl,

        @JsonProperty("default_branch")
        String defaultBranch,

        @JsonProperty("private")
        boolean isPrivate,

        @JsonProperty("language")
        String language

) {
}