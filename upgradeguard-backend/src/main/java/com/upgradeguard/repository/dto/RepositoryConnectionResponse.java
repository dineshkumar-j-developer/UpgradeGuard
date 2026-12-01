package com.upgradeguard.repository.dto;

import java.time.Instant;
import java.util.UUID;

public record RepositoryConnectionResponse(
        UUID id,
        UUID projectId,
        String repositoryUrl,
        String provider,
        Instant connectedAt
) {
}