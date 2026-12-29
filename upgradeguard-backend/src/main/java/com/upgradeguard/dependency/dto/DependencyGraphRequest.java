package com.upgradeguard.dependency.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Request contract for {@code POST /api/dependencies/graphs}.
 * Either {@code repositoryUrl} or a non-empty {@code buildFiles} list must be supplied.
 */
public record DependencyGraphRequest(
        @Size(max = 2048, message = "repositoryUrl cannot exceed 2048 characters")
        String repositoryUrl,

        @Valid
        List<BuildFileInput> buildFiles,

        List<String> jdkVersions,

        @Valid
        List<OperatingSystemInput> operatingSystems,

        Map<String, String> userProperties,

        Set<String> explicitlyActiveProfiles,

        Set<String> explicitlyInactiveProfiles,

        @Size(max = 1024, message = "projectDirectory cannot exceed 1024 characters")
        String projectDirectory,

        Boolean offline,

        @Size(max = 1024, message = "localRepositoryPath cannot exceed 1024 characters")
        String localRepositoryPath,

        @Min(value = 1, message = "maxContexts must be at least 1")
        @Max(value = 32, message = "maxContexts cannot exceed 32")
        Integer maxContexts
) {
}
