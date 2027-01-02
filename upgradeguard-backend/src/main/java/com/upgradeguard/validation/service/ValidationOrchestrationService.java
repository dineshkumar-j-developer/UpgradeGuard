package com.upgradeguard.validation.service;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyDiscoveryService;
import com.upgradeguard.dependency.discovery.DependencyFileRole;
import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.impact.reduction.dto.ContextReductionResponse;
import com.upgradeguard.impact.reduction.dto.RepresentativeContextGroup;
import com.upgradeguard.impact.reduction.service.ContextReductionService;
import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import com.upgradeguard.upgrade.service.MavenPomVersionUpdater;
import com.upgradeguard.validation.dto.ContextValidationTrace;
import com.upgradeguard.validation.dto.RepresentativeValidationResult;
import com.upgradeguard.validation.dto.SnapshotKind;
import com.upgradeguard.validation.dto.ValidationEvidence;
import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.dto.ValidationResourceLimits;
import com.upgradeguard.validation.dto.ValidationResponse;
import com.upgradeguard.validation.dto.ValidationResultStatus;
import com.upgradeguard.validation.dto.ValidationStage;
import com.upgradeguard.validation.dto.ValidationSummaryResponse;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Orchestrates isolated Docker Maven validation against the representative build
 * contexts produced by {@link ContextReductionService} and traces every original
 * context back to its representative validation result.
 */
@Service
public class ValidationOrchestrationService {

    private static final List<ValidationStage> DEFAULT_STAGES = List.of(
            ValidationStage.DEPENDENCY_RESOLUTION,
            ValidationStage.COMPILE,
            ValidationStage.TEST,
            ValidationStage.PACKAGE
    );

    private final DependencyDiscoveryService dependencyDiscoveryService;
    private final ContextReductionService contextReductionService;
    private final MavenPomVersionUpdater pomVersionUpdater;
    private final DockerMavenValidationRunner validationRunner;
    private final ManagedRepositoryPathResolver managedRepositoryPathResolver;
    private final ValidationQuotaGuard quotaGuard;

    public ValidationOrchestrationService(
            DependencyDiscoveryService dependencyDiscoveryService,
            ContextReductionService contextReductionService,
            MavenPomVersionUpdater pomVersionUpdater,
            DockerMavenValidationRunner validationRunner
    ) {
        this(
                dependencyDiscoveryService,
                contextReductionService,
                pomVersionUpdater,
                validationRunner,
                new ManagedRepositoryPathResolver(System.getProperty("java.io.tmpdir") + "/upgradeguard-managed-repos"),
                new ValidationQuotaGuard()
        );
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ValidationOrchestrationService(
            DependencyDiscoveryService dependencyDiscoveryService,
            ContextReductionService contextReductionService,
            MavenPomVersionUpdater pomVersionUpdater,
            DockerMavenValidationRunner validationRunner,
            ManagedRepositoryPathResolver managedRepositoryPathResolver,
            ValidationQuotaGuard quotaGuard
    ) {
        this.dependencyDiscoveryService = dependencyDiscoveryService;
        this.contextReductionService = contextReductionService;
        this.pomVersionUpdater = pomVersionUpdater;
        this.validationRunner = validationRunner;
        this.managedRepositoryPathResolver = managedRepositoryPathResolver;
        this.quotaGuard = quotaGuard;
    }

    public ValidationResponse validate(ValidationRequest request)
            throws IOException, InterruptedException {
        quotaGuard.validateRequest(request);

        List<BuildFileContent> originalSnapshot = loadOriginalSnapshot(request);
        // Secure default: offline / no-network mode unless caller explicitly passes offline=false.
        boolean offline = request.offline() == null || request.offline();
        ValidationResourceLimits limits = request.limits() == null
                ? ValidationResourceLimits.defaults(offline)
                : request.limits().withDefaults(offline);
        quotaGuard.validateLimits(limits);
        List<ValidationStage> stages = (request.stages() == null || request.stages().isEmpty())
                ? DEFAULT_STAGES
                : List.copyOf(request.stages());

        Path localRepoPath = managedRepositoryPathResolver.resolveManagedRepository(request.managedRepositoryId());

        // 1. Reduce build contexts via existing Part 2 pipeline.
        UpgradeSimulationRequest simulationRequest = new UpgradeSimulationRequest(
                request.repositoryUrl(),
                request.buildFiles(),
                request.upgrades(),
                request.jdkVersions(),
                request.operatingSystems(),
                request.userProperties(),
                request.explicitlyActiveProfiles(),
                request.explicitlyInactiveProfiles(),
                request.projectDirectory(),
                offline,
                localRepoPath == null ? null : localRepoPath.toString(),
                request.maxContexts()
        );
        ContextReductionResponse reduction = contextReductionService.simulateAndReduce(simulationRequest);

        // 2. Apply upgrades to an isolated working copy without touching originalSnapshot.
        MavenPomVersionUpdater.UpdateResult updateResult = pomVersionUpdater.applyUpgrades(
                originalSnapshot,
                request.upgrades(),
                localRepoPath
        );
        List<BuildFileContent> upgradedSnapshot = updateResult.updatedBuildFiles();

        // 3. Validate original and upgraded snapshots independently per representative context.
        List<RepresentativeValidationResult> repResults = new ArrayList<>();
        List<ContextValidationTrace> traces = new ArrayList<>();
        List<DiagnosticResponse> diagnostics = new ArrayList<>(reduction.diagnostics());

        int passedCount = 0;
        int regressionCount = 0;
        int preExistingCount = 0;
        int inconclusiveCount = 0;
        int infraFailCount = 0;
        int timedOutCount = 0;
        int cancelledCount = 0;

        for (RepresentativeContextGroup group : reduction.groups()) {
            ValidationEvidence originalEvidence = validationRunner.runValidation(
                    SnapshotKind.ORIGINAL,
                    group.representativeContext(),
                    originalSnapshot,
                    localRepoPath,
                    stages,
                    limits
            );
            ValidationEvidence upgradedEvidence = validationRunner.runValidation(
                    SnapshotKind.UPGRADED,
                    group.representativeContext(),
                    upgradedSnapshot,
                    localRepoPath,
                    stages,
                    limits
            );

            String outcome = classifyPairOutcome(originalEvidence.status(), upgradedEvidence.status());

            if (isStatus(originalEvidence, ValidationResultStatus.INFRASTRUCTURE_FAILED)
                    || isStatus(upgradedEvidence, ValidationResultStatus.INFRASTRUCTURE_FAILED)) {
                infraFailCount++;
            }
            if (isStatus(originalEvidence, ValidationResultStatus.TIMED_OUT)
                    || isStatus(upgradedEvidence, ValidationResultStatus.TIMED_OUT)) {
                timedOutCount++;
            }
            if (isStatus(originalEvidence, ValidationResultStatus.CANCELLED)
                    || isStatus(upgradedEvidence, ValidationResultStatus.CANCELLED)) {
                cancelledCount++;
            }

            switch (outcome) {
                case "PASSED" -> passedCount++;
                case "REGRESSION_DETECTED" -> regressionCount++;
                case "PRE_EXISTING_FAILURE" -> preExistingCount++;
                default -> inconclusiveCount++;
            }

            repResults.add(new RepresentativeValidationResult(
                    group.groupId(),
                    group.representativeContextId(),
                    group.representedContextIds(),
                    group.signatureHash(),
                    group.confidence(),
                    originalEvidence,
                    upgradedEvidence,
                    outcome
            ));

            for (String originalCtxId : group.representedContextIds()) {
                traces.add(new ContextValidationTrace(
                        originalCtxId,
                        group.groupId(),
                        group.representativeContextId(),
                        group.confidence(),
                        outcome,
                        originalEvidence.status(),
                        upgradedEvidence.status()
                ));
            }
        }

        traces.sort(Comparator.comparing(ContextValidationTrace::originalContextId));

        String overallStatus = determineOverallStatus(
                repResults.size(),
                inconclusiveCount,
                infraFailCount,
                cancelledCount
        );

        ValidationSummaryResponse summary = new ValidationSummaryResponse(
                reduction.summary().originalContextCount(),
                repResults.size(),
                passedCount,
                regressionCount,
                preExistingCount,
                inconclusiveCount,
                infraFailCount,
                timedOutCount,
                cancelledCount
        );

        return new ValidationResponse(
                reduction.project(),
                overallStatus,
                summary,
                List.copyOf(repResults),
                List.copyOf(traces),
                List.copyOf(diagnostics),
                ValidationResponse.DEFAULT_COMPATIBILITY_NOTE
        );
    }

    private String classifyPairOutcome(
            ValidationResultStatus original,
            ValidationResultStatus upgraded
    ) {
        if (isNonConclusive(original) || isNonConclusive(upgraded)) {
            return "INCONCLUSIVE";
        }
        if (original == ValidationResultStatus.PASSED && upgraded == ValidationResultStatus.PASSED) {
            return "PASSED";
        }
        if (original == ValidationResultStatus.PASSED) {
            return "REGRESSION_DETECTED";
        }
        return "PRE_EXISTING_FAILURE";
    }

    private boolean isNonConclusive(ValidationResultStatus status) {
        return status == ValidationResultStatus.INFRASTRUCTURE_FAILED
                || status == ValidationResultStatus.TIMED_OUT
                || status == ValidationResultStatus.CANCELLED;
    }

    private boolean isStatus(ValidationEvidence evidence, ValidationResultStatus target) {
        return evidence != null && evidence.status() == target;
    }

    private String determineOverallStatus(
            int repCount,
            int inconclusiveCount,
            int infraFailCount,
            int cancelledCount
    ) {
        if (repCount == 0) {
            return "COMPLETED";
        }
        if (cancelledCount == repCount && inconclusiveCount == repCount) {
            return "CANCELLED";
        }
        if (infraFailCount == repCount && inconclusiveCount == repCount) {
            return "INFRASTRUCTURE_FAILED";
        }
        if (inconclusiveCount > 0) {
            return "PARTIAL";
        }
        return "COMPLETED";
    }

    private List<BuildFileContent> loadOriginalSnapshot(ValidationRequest request)
            throws IOException, InterruptedException {
        boolean hasRepoUrl = request.repositoryUrl() != null && !request.repositoryUrl().isBlank();
        boolean hasBuildFiles = request.buildFiles() != null && !request.buildFiles().isEmpty();
        if (!hasRepoUrl && !hasBuildFiles) {
            throw new IllegalArgumentException(
                    "Either repositoryUrl or a non-empty buildFiles list is required."
            );
        }
        if (hasBuildFiles) {
            List<BuildFileContent> files = new ArrayList<>();
            for (BuildFileInput input : request.buildFiles()) {
                Path rel = Path.of(input.filePath()).normalize();
                if (rel.isAbsolute() || rel.startsWith("..") || rel.getFileName() == null) {
                    throw new IllegalArgumentException("filePath must be a safe relative path: " + input.filePath());
                }
                String fileName = rel.getFileName().toString();
                String normalized = rel.toString().replace('\\', '/');
                DependencyFileRole role = "pom.xml".equals(normalized)
                        ? DependencyFileRole.ROOT_BUILD
                        : DependencyFileRole.MODULE_BUILD;
                files.add(new BuildFileContent(fileName, normalized, BuildTool.MAVEN, role, input.content()));
            }
            return List.copyOf(files);
        }
        return dependencyDiscoveryService.discoverBuildFiles(request.repositoryUrl().trim());
    }
}
