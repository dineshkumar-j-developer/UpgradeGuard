package com.upgradeguard.validation.dto;

import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.dto.OperatingSystemInput;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Request contract for {@code POST /api/validation/run} and {@code POST /api/analysis/run}.
 */
public record ValidationRequest(
        @Size(max = 2048, message = "repositoryUrl cannot exceed 2048 characters")
        String repositoryUrl,

        List<@Valid BuildFileInput> buildFiles,

        @NotEmpty(message = "At least one upgrade proposal is required")
        List<@Valid UpgradeProposalInput> upgrades,

        List<String> jdkVersions,

        List<@Valid OperatingSystemInput> operatingSystems,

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
        Integer maxContexts,

        List<ValidationStage> stages,

        @Valid
        ValidationResourceLimits limits,

        UUID snapshotId,

        UUID upgradedSnapshotId
) {
    public ValidationRequest(
            String repositoryUrl,
            List<BuildFileInput> buildFiles,
            List<UpgradeProposalInput> upgrades,
            List<String> jdkVersions,
            List<OperatingSystemInput> operatingSystems,
            Map<String, String> userProperties,
            Set<String> explicitlyActiveProfiles,
            Set<String> explicitlyInactiveProfiles,
            String projectDirectory,
            Boolean offline,
            String localRepositoryPath,
            Integer maxContexts,
            List<ValidationStage> stages,
            ValidationResourceLimits limits
    ) {
        this(
                repositoryUrl, buildFiles, upgrades, jdkVersions, operatingSystems,
                userProperties, explicitlyActiveProfiles, explicitlyInactiveProfiles,
                projectDirectory, offline, localRepositoryPath, maxContexts,
                stages, limits, null, null
        );
    }
}
