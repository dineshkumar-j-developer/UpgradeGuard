
package com.upgradeguard.github.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record GitHubFileResponse(

        String name,

        String path,

        String type,

        String sha,

        @JsonProperty("download_url")
        String downloadUrl

) {
}
