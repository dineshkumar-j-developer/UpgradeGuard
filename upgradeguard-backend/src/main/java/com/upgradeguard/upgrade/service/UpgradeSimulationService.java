package com.upgradeguard.upgrade.service;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyDiscoveryService;
import com.upgradeguard.dependency.discovery.DependencyFileRole;
import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.dto.ContextGraphResponse;
import com.upgradeguard.dependency.dto.DependencyGraphRequest;
import com.upgradeguard.dependency.dto.DependencyGraphResponse;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.github.dto.RepositorySnapshot;
import com.upgradeguard.github.service.GitHubService;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.upgrade.dto.ContextBeforeAfterResponse;
import com.upgradeguard.upgrade.dto.UpgradeApplicationStatus;
import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import com.upgradeguard.upgrade.dto.UpgradeSimulationResponse;
import com.upgradeguard.upgrade.dto.UpgradeSimulationSummaryResponse;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Orchestrates isolated Maven dependency upgrade simulation by applying proposed
 * version updates to a working snapshot copy and resolving before/after dependency
 * graphs using the existing Part 1 graph API service.
 */
@Service
public class UpgradeSimulationService {

    private final DependencyDiscoveryService dependencyDiscoveryService;
    private final GitHubService gitHubService;
    private final DependencyContextGraphApiService contextGraphApiService;
    private final MavenPomVersionUpdater pomVersionUpdater;

    public UpgradeSimulationService(
            DependencyDiscoveryService dependencyDiscoveryService,
            GitHubService gitHubService,
            DependencyContextGraphApiService contextGraphApiService,
            MavenPomVersionUpdater pomVersionUpdater
    ) {
        this.dependencyDiscoveryService = dependencyDiscoveryService;
        this.gitHubService = gitHubService;
        this.contextGraphApiService = contextGraphApiService;
        this.pomVersionUpdater = pomVersionUpdater;
    }

    public UpgradeSimulationResponse simulate(UpgradeSimulationRequest request)
            throws IOException, InterruptedException {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }
        if (request.upgrades() == null || request.upgrades().isEmpty()) {
            throw new IllegalArgumentException("At least one upgrade proposal is required.");
        }

        SnapshotData originalSnapshot = loadOriginalSnapshot(request);
        List<BuildFileInput> originalBuildFileInputs = toBuildFileInputs(originalSnapshot.buildFiles());

        // 1. Resolve BEFORE graphs on the untouched original snapshot.
        DependencyGraphRequest beforeRequest = new DependencyGraphRequest(
                originalSnapshot.projectInfo().repositoryUrl(),
                originalBuildFileInputs,
                request.jdkVersions(),
                request.operatingSystems(),
                request.userProperties(),
                request.explicitlyActiveProfiles(),
                request.explicitlyInactiveProfiles(),
                request.projectDirectory(),
                request.offline(),
                request.localRepositoryPath(),
                request.maxContexts()
        );
        DependencyGraphResponse beforeGraphs = contextGraphApiService.resolveGraphs(beforeRequest);

        // 2. Apply upgrade proposals to an isolated working copy.
        Path localRepoPath = (request.localRepositoryPath() != null && !request.localRepositoryPath().isBlank())
                ? Path.of(request.localRepositoryPath().trim()).toAbsolutePath().normalize()
                : null;

        MavenPomVersionUpdater.UpdateResult updateResult = pomVersionUpdater.applyUpgrades(
                originalSnapshot.buildFiles(),
                request.upgrades(),
                localRepoPath
        );

        List<AppliedUpgradeResponse> upgradeResults = updateResult.upgradeResults();
        int appliedCount = countByStatus(upgradeResults, UpgradeApplicationStatus.APPLIED);
        int ambiguousCount = countByStatus(upgradeResults, UpgradeApplicationStatus.AMBIGUOUS);
        int unsupportedCount = countByStatus(upgradeResults, UpgradeApplicationStatus.UNSUPPORTED);
        int notFoundCount = countByStatus(upgradeResults, UpgradeApplicationStatus.NOT_FOUND);
        int unchangedCount = countByStatus(upgradeResults, UpgradeApplicationStatus.UNCHANGED);

        // 3. Resolve AFTER graphs on the isolated working snapshot (only if changes were applied).
        DependencyGraphResponse afterGraphs;
        if (appliedCount > 0) {
            List<BuildFileInput> updatedInputs = toBuildFileInputs(updateResult.updatedBuildFiles());
            DependencyGraphRequest afterRequest = new DependencyGraphRequest(
                    originalSnapshot.projectInfo().repositoryUrl(),
                    updatedInputs,
                    request.jdkVersions(),
                    request.operatingSystems(),
                    request.userProperties(),
                    request.explicitlyActiveProfiles(),
                    request.explicitlyInactiveProfiles(),
                    request.projectDirectory(),
                    request.offline(),
                    request.localRepositoryPath(),
                    request.maxContexts()
            );
            afterGraphs = contextGraphApiService.resolveGraphs(afterRequest);
        } else {
            afterGraphs = beforeGraphs;
        }

        // 4. Pair before and after graphs by context identity.
        Map<String, ContextGraphResponse> afterByContextId = new LinkedHashMap<>();
        for (ContextGraphResponse afterCtx : afterGraphs.contexts()) {
            afterByContextId.put(afterCtx.contextId(), afterCtx);
        }

        List<ContextBeforeAfterResponse> contextPairs = new ArrayList<>();
        for (ContextGraphResponse beforeCtx : beforeGraphs.contexts()) {
            ContextGraphResponse afterCtx = afterByContextId.get(beforeCtx.contextId());
            contextPairs.add(new ContextBeforeAfterResponse(
                    beforeCtx.contextId(),
                    beforeCtx.jdkVersion(),
                    beforeCtx.operatingSystem(),
                    beforeCtx.userProperties(),
                    beforeCtx.activeProfiles(),
                    beforeCtx.inactiveProfiles(),
                    beforeCtx,
                    afterCtx
            ));
        }

        List<DiagnosticResponse> diagnostics = new ArrayList<>(beforeGraphs.diagnostics());
        if (appliedCount > 0) {
            diagnostics.addAll(afterGraphs.diagnostics());
        }

        String simulationStatus = determineSimulationStatus(
                appliedCount,
                ambiguousCount,
                unsupportedCount,
                notFoundCount,
                unchangedCount,
                afterGraphs
        );

        UpgradeSimulationSummaryResponse summary = new UpgradeSimulationSummaryResponse(
                request.upgrades().size(),
                appliedCount,
                ambiguousCount,
                unsupportedCount,
                notFoundCount,
                unchangedCount,
                contextPairs.size(),
                beforeGraphs.summary().completeGraphs(),
                beforeGraphs.summary().partialGraphs(),
                beforeGraphs.summary().failedGraphs(),
                afterGraphs.summary().completeGraphs(),
                afterGraphs.summary().partialGraphs(),
                afterGraphs.summary().failedGraphs()
        );

        return new UpgradeSimulationResponse(
                originalSnapshot.projectInfo(),
                simulationStatus,
                summary,
                upgradeResults,
                List.copyOf(contextPairs),
                List.copyOf(diagnostics),
                UpgradeSimulationResponse.DEFAULT_COMPATIBILITY_NOTE
        );
    }

    private SnapshotData loadOriginalSnapshot(UpgradeSimulationRequest request)
            throws IOException, InterruptedException {
        boolean hasRepoUrl = request.repositoryUrl() != null && !request.repositoryUrl().isBlank();
        boolean hasBuildFiles = request.buildFiles() != null && !request.buildFiles().isEmpty();

        if (!hasRepoUrl && !hasBuildFiles) {
            throw new IllegalArgumentException(
                    "Either repositoryUrl or a non-empty buildFiles list is required."
            );
        }

        if (hasBuildFiles) {
            List<BuildFileContent> snapshot = new ArrayList<>();
            for (BuildFileInput input : request.buildFiles()) {
                Path path = Path.of(input.filePath()).normalize();
                if (path.isAbsolute() || path.startsWith("..") || path.getFileName() == null) {
                    throw new IllegalArgumentException(
                            "filePath must be a safe relative path: " + input.filePath()
                    );
                }
                String fileName = path.getFileName().toString();
                if (!"pom.xml".equals(fileName)) {
                    throw new IllegalArgumentException(
                            "Only Maven pom.xml files are supported in buildFiles: " + input.filePath()
                    );
                }
                String normalized = path.toString().replace('\\', '/');
                DependencyFileRole role = "pom.xml".equals(normalized)
                        ? DependencyFileRole.ROOT_BUILD
                        : DependencyFileRole.MODULE_BUILD;
                snapshot.add(new BuildFileContent(fileName, normalized, BuildTool.MAVEN, role, input.content()));
            }
            ProjectInfoResponse info = new ProjectInfoResponse(
                    hasRepoUrl ? DependencyContextGraphApiService.sanitize(request.repositoryUrl().trim()) : null,
                    null
            );
            return new SnapshotData(info, List.copyOf(snapshot));
        }

        String trimmedUrl = request.repositoryUrl().trim();
        RepositorySnapshot repoSnapshot = gitHubService.getRepositorySnapshot(trimmedUrl);
        List<BuildFileContent> discovered = dependencyDiscoveryService.discoverBuildFiles(trimmedUrl);
        if (discovered.isEmpty()) {
            throw new IllegalArgumentException(
                    "No Maven build files were found in repository: "
                            + DependencyContextGraphApiService.sanitize(trimmedUrl)
            );
        }
        ProjectInfoResponse info = new ProjectInfoResponse(
                DependencyContextGraphApiService.sanitize(trimmedUrl),
                repoSnapshot == null ? null : repoSnapshot.commitSha()
        );
        return new SnapshotData(info, List.copyOf(discovered));
    }

    private List<BuildFileInput> toBuildFileInputs(List<BuildFileContent> files) {
        return files.stream()
                .filter(f -> f.buildTool() == BuildTool.MAVEN)
                .map(f -> new BuildFileInput(f.filePath(), f.content()))
                .toList();
    }

    private int countByStatus(List<AppliedUpgradeResponse> results, UpgradeApplicationStatus status) {
        return (int) results.stream().filter(r -> r.status() == status).count();
    }

    private String determineSimulationStatus(
            int appliedCount,
            int ambiguousCount,
            int unsupportedCount,
            int notFoundCount,
            int unchangedCount,
            DependencyGraphResponse afterGraphs
    ) {
        if (appliedCount == 0) {
            if (unchangedCount > 0 && ambiguousCount == 0 && unsupportedCount == 0 && notFoundCount == 0) {
                return "NO_CHANGES";
            }
            return "FAILED";
        }
        boolean hasUnapplied = ambiguousCount > 0 || unsupportedCount > 0 || notFoundCount > 0;
        boolean hasIncompleteAfter = afterGraphs.summary().partialGraphs() > 0
                || afterGraphs.summary().failedGraphs() > 0;
        if (hasUnapplied || hasIncompleteAfter) {
            return "PARTIAL";
        }
        return "SIMULATED";
    }

    private record SnapshotData(
            ProjectInfoResponse projectInfo,
            List<BuildFileContent> buildFiles
    ) {
    }
}
