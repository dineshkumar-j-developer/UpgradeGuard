package com.upgradeguard.repository.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RepositoryConnectionRequest(

        @NotBlank(message = "Repository URL is required")
        @Size(max = 2048, message = "Repository URL cannot exceed 2048 characters")
        String repositoryUrl

) {
}