package com.upgradeguard.dependency.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Raw Maven build file content submitted directly in API requests.
 */
public record BuildFileInput(
        @NotBlank(message = "filePath is required")
        @Size(max = 512, message = "filePath cannot exceed 512 characters")
        String filePath,

        @NotBlank(message = "content is required")
        String content
) {
}
