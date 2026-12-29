package com.upgradeguard.upgrade.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Single Maven dependency upgrade proposal.
 */
public record UpgradeProposalInput(
        @NotBlank(message = "groupId is required")
        @Size(max = 256, message = "groupId cannot exceed 256 characters")
        String groupId,

        @NotBlank(message = "artifactId is required")
        @Size(max = 256, message = "artifactId cannot exceed 256 characters")
        String artifactId,

        @NotBlank(message = "targetVersion is required")
        @Size(max = 128, message = "targetVersion cannot exceed 128 characters")
        String targetVersion,

        @Size(max = 64, message = "type cannot exceed 64 characters")
        String type,

        @Size(max = 128, message = "classifier cannot exceed 128 characters")
        String classifier,

        @Size(max = 512, message = "sourceFile cannot exceed 512 characters")
        String sourceFile,

        @Size(max = 256, message = "profileId cannot exceed 256 characters")
        String profileId
) {
}
