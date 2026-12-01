package com.upgradeguard.project.dto;

import java.time.Instant;
import java.util.UUID;

public record ProjectResponse(
        UUID id,
        String name,
        String description,
        String repositoryUrl,
        Instant createdAt,
        Instant updatedAt
) {
}