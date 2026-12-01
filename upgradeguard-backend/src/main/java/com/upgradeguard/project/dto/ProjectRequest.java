package com.upgradeguard.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProjectRequest(

        @NotBlank(message = "Project name is required")
        @Size(max = 120, message = "Project name cannot exceed 120 characters")
        String name,

        String description,

        @Size(max = 2048, message = "Repository URL cannot exceed 2048 characters")
        String repositoryUrl

) {
}