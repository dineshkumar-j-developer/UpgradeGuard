package com.upgradeguard.validation.dto;

import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.dto.OperatingSystemInput;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Request contract for {@code POST /api/validation/run} and {@code POST /api/analysis/run}.
 *
 * <p>Arbitrary host filesystem paths are intentionally forbidden (UG-SEC-002).
 * Callers may only reference an opaque {@code managedRepositoryId} resolved strictly
 * inside the application-managed root directory.
 */
public record ValidationRequest(
        @Size(max = 2048, message = "repositoryUrl cannot exceed 2048 characters")
        String repositoryUrl,

        @Size(max = 128, message = "buildFiles cannot exceed 128 entries")
        List<@Valid BuildFileInput> buildFiles,

        @NotEmpty(message = "At least one upgrade proposal is required")
        @Size(max = 50, message = "upgrades cannot exceed 50 entries")
        List<@Valid UpgradeProposalInput> upgrades,

        @Size(max = 8, message = "jdkVersions cannot exceed 8 entries")
        List<String> jdkVersions,

        @Size(max = 8, message = "operatingSystems cannot exceed 8 entries")
        List<@Valid OperatingSystemInput> operatingSystems,

        @Size(max = 32, message = "userProperties cannot exceed 32 entries")
        Map<String, String> userProperties,

        @Size(max = 32, message = "explicitlyActiveProfiles cannot exceed 32 entries")
        Set<String> explicitlyActiveProfiles,

        @Size(max = 32, message = "explicitlyInactiveProfiles cannot exceed 32 entries")
        Set<String> explicitlyInactiveProfiles,

        @Size(max = 1024, message = "projectDirectory cannot exceed 1024 characters")
        String projectDirectory,

        Boolean offline,

        @Size(max = 64, message = "managedRepositoryId cannot exceed 64 characters")
        @Pattern(regexp = "^$|^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$",
                message = "managedRepositoryId must be an opaque identifier matching [A-Za-z0-9][A-Za-z0-9_-]{0,63}")
        String managedRepositoryId,

        @Min(value = 1, message = "maxContexts must be at least 1")
        @Max(value = 32, message = "maxContexts cannot exceed 32")
        Integer maxContexts,

        @Size(max = 8, message = "stages cannot exceed 8 entries")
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
            String managedRepositoryId,
            Integer maxContexts,
            List<ValidationStage> stages,
            ValidationResourceLimits limits
    ) {
        this(
                repositoryUrl, buildFiles, upgrades, jdkVersions, operatingSystems,
                userProperties, explicitlyActiveProfiles, explicitlyInactiveProfiles,
                projectDirectory, offline, managedRepositoryId, maxContexts,
                stages, limits, null, null
        );
    }
}
