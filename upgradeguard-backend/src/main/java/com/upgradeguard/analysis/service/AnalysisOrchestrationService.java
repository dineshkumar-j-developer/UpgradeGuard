package com.upgradeguard.analysis.service;

import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.AnalysisStageStatus;
import com.upgradeguard.analysis.dto.BuildContextSummaryResponse;
import com.upgradeguard.analysis.dto.StageExecutionRecord;
import com.upgradeguard.analysis.job.AnalysisJobService.JobCancelledException;
import com.upgradeguard.analysis.job.AnalysisProgressListener;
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
import com.upgradeguard.dependency.graph.MavenResolverConfiguration;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.github.dto.RepositorySnapshot;
import com.upgradeguard.github.service.GitHubService;
import com.upgradeguard.impact.analyzer.ApiUsageAnalyzer;
import com.upgradeguard.impact.analyzer.SourceCodeAnalyzer;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.SourceCodeAnalysisResult;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.service.GraphComparisonService;
import com.upgradeguard.impact.reduction.dto.ContextReductionResponse;
import com.upgradeguard.impact.reduction.dto.RepresentativeContextGroup;
import com.upgradeguard.impact.reduction.service.ContextReductionService;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.impact.risk.service.UpgradeRiskAssessor;
import com.upgradeguard.impact.signature.dto.ImpactSignatureResponse;
import com.upgradeguard.impact.signature.service.ImpactSignatureService;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.upgrade.dto.ContextBeforeAfterResponse;
import com.upgradeguard.upgrade.dto.UpgradeApplicationStatus;
import com.upgradeguard.upgrade.dto.UpgradeSimulationResponse;
import com.upgradeguard.upgrade.dto.UpgradeSimulationSummaryResponse;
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
import com.upgradeguard.validation.service.DockerMavenValidationRunner;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Single-pass end-to-end orchestration of UpgradeGuard's upgrade analysis pipeline.
 * Passes intermediate results directly between stages so repository retrieval,
 * upgrade application, context generation, and graph resolution each execute once.
 */
@Service
public class AnalysisOrchestrationService {

    private static final List<ValidationStage> DEFAULT_STAGES = List.of(
            ValidationStage.DEPENDENCY_RESOLUTION,
            ValidationStage.COMPILE,
            ValidationStage.TEST,
            ValidationStage.PACKAGE
    );

    private final DependencyDiscoveryService dependencyDiscoveryService;
    private final GitHubService gitHubService;
    private final DependencyContextGraphApiService contextGraphApiService;
    private final MavenPomVersionUpdater pomVersionUpdater;
    private final GraphComparisonService graphComparisonService;
    private final ImpactSignatureService impactSignatureService;
    private final ContextReductionService contextReductionService;
    private final DockerMavenValidationRunner validationRunner;
    private final UpgradeRiskAssessor riskAssessor;
    private final AnalysisPersistenceService persistenceService;
    private final SourceCodeAnalyzer sourceCodeAnalyzer;
    private final ApiUsageAnalyzer apiUsageAnalyzer;
    private final com.upgradeguard.validation.service.ManagedRepositoryPathResolver managedRepositoryPathResolver;
    private final com.upgradeguard.validation.service.ValidationQuotaGuard quotaGuard;

    public AnalysisOrchestrationService(
            DependencyDiscoveryService dependencyDiscoveryService,
            GitHubService gitHubService,
            DependencyContextGraphApiService contextGraphApiService,
            MavenPomVersionUpdater pomVersionUpdater,
            GraphComparisonService graphComparisonService,
            ImpactSignatureService impactSignatureService,
            ContextReductionService contextReductionService,
            DockerMavenValidationRunner validationRunner,
            UpgradeRiskAssessor riskAssessor
    ) {
        this(
                dependencyDiscoveryService,
                gitHubService,
                contextGraphApiService,
                pomVersionUpdater,
                graphComparisonService,
                impactSignatureService,
                contextReductionService,
                validationRunner,
                riskAssessor,
                null,
                null,
                null
        );
    }

    public AnalysisOrchestrationService(
            DependencyDiscoveryService dependencyDiscoveryService,
            GitHubService gitHubService,
            DependencyContextGraphApiService contextGraphApiService,
            MavenPomVersionUpdater pomVersionUpdater,
            GraphComparisonService graphComparisonService,
            ImpactSignatureService impactSignatureService,
            ContextReductionService contextReductionService,
            DockerMavenValidationRunner validationRunner,
            UpgradeRiskAssessor riskAssessor,
            AnalysisPersistenceService persistenceService
    ) {
        this(
                dependencyDiscoveryService,
                gitHubService,
                contextGraphApiService,
                pomVersionUpdater,
                graphComparisonService,
                impactSignatureService,
                contextReductionService,
                validationRunner,
                riskAssessor,
                persistenceService,
                null,
                null
        );
    }

    public AnalysisOrchestrationService(
            DependencyDiscoveryService dependencyDiscoveryService,
            GitHubService gitHubService,
            DependencyContextGraphApiService contextGraphApiService,
            MavenPomVersionUpdater pomVersionUpdater,
            GraphComparisonService graphComparisonService,
            ImpactSignatureService impactSignatureService,
            ContextReductionService contextReductionService,
            DockerMavenValidationRunner validationRunner,
            UpgradeRiskAssessor riskAssessor,
            AnalysisPersistenceService persistenceService,
            SourceCodeAnalyzer sourceCodeAnalyzer,
            ApiUsageAnalyzer apiUsageAnalyzer
    ) {
        this(
                dependencyDiscoveryService,
                gitHubService,
                contextGraphApiService,
                pomVersionUpdater,
                graphComparisonService,
                impactSignatureService,
                contextReductionService,
                validationRunner,
                riskAssessor,
                persistenceService,
                sourceCodeAnalyzer,
                apiUsageAnalyzer,
                new com.upgradeguard.validation.service.ManagedRepositoryPathResolver(
                        System.getProperty("java.io.tmpdir") + "/upgradeguard-managed-repos"),
                new com.upgradeguard.validation.service.ValidationQuotaGuard()
        );
    }

    @Autowired
    public AnalysisOrchestrationService(
            DependencyDiscoveryService dependencyDiscoveryService,
            GitHubService gitHubService,
            DependencyContextGraphApiService contextGraphApiService,
            MavenPomVersionUpdater pomVersionUpdater,
            GraphComparisonService graphComparisonService,
            ImpactSignatureService impactSignatureService,
            ContextReductionService contextReductionService,
            DockerMavenValidationRunner validationRunner,
            UpgradeRiskAssessor riskAssessor,
            AnalysisPersistenceService persistenceService,
            SourceCodeAnalyzer sourceCodeAnalyzer,
            ApiUsageAnalyzer apiUsageAnalyzer,
            com.upgradeguard.validation.service.ManagedRepositoryPathResolver managedRepositoryPathResolver,
            com.upgradeguard.validation.service.ValidationQuotaGuard quotaGuard
    ) {
        this.dependencyDiscoveryService = dependencyDiscoveryService;
        this.gitHubService = gitHubService;
        this.contextGraphApiService = contextGraphApiService;
        this.pomVersionUpdater = pomVersionUpdater;
        this.graphComparisonService = graphComparisonService;
        this.impactSignatureService = impactSignatureService;
        this.contextReductionService = contextReductionService;
        this.validationRunner = validationRunner;
        this.riskAssessor = riskAssessor;
        this.persistenceService = persistenceService;
        this.sourceCodeAnalyzer = sourceCodeAnalyzer;
        this.apiUsageAnalyzer = apiUsageAnalyzer;
        this.managedRepositoryPathResolver = managedRepositoryPathResolver;
        this.quotaGuard = quotaGuard;
    }

    public AnalysisResponse runAnalysis(ValidationRequest request)
            throws IOException, InterruptedException {
        return runAnalysis(request, null, null);
    }

    public AnalysisResponse runAnalysis(ValidationRequest request, UUID ownerUserId)
            throws IOException, InterruptedException {
        return runAnalysis(request, ownerUserId, null);
    }

    public AnalysisResponse runAnalysis(
            ValidationRequest request,
            UUID ownerUserId,
            AnalysisProgressListener progressListener
    ) throws IOException, InterruptedException {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }
        if (request.upgrades() == null || request.upgrades().isEmpty()) {
            throw new IllegalArgumentException("At least one upgrade proposal is required.");
        }
        if ((request.snapshotId() != null || request.upgradedSnapshotId() != null) && ownerUserId == null) {
            throw new IllegalArgumentException(
                    "Authentication is required to associate dependency snapshots with an analysis run."
            );
        }

        AnalysisProgressListener listener = progressListener == null ? AnalysisProgressListener.NO_OP : progressListener;
        String analysisId = "an-" + UUID.randomUUID().toString().substring(0, 12);
        List<StageExecutionRecord> stages = new ArrayList<>();
        Set<DiagnosticResponse> allDiagnostics = new LinkedHashSet<>();

        // Stage 1: Snapshot & Maven discovery (executed ONCE).
        reportStageAndCheckCancel(listener, "DISCOVERY", 5);
        long s1 = now();
        LoadedSnapshot originalSnapshot = loadSnapshotOnce(request);
        stages.add(new StageExecutionRecord(
                "DISCOVERY",
                AnalysisStageStatus.SUCCEEDED,
                elapsedMs(s1),
                "Loaded " + originalSnapshot.files().size() + " Maven POM file(s)."
        ));

        List<BuildFileInput> originalInputs = toBuildFileInputs(originalSnapshot.files());
        if (quotaGuard != null) {
            quotaGuard.validateRequest(request);
        }
        Path localRepoPath = managedRepositoryPathResolver != null
                ? managedRepositoryPathResolver.resolveManagedRepository(request.managedRepositoryId())
                : null;
        String resolvedRepoPathString = localRepoPath == null ? null : localRepoPath.toString();
        boolean offline = request.offline() == null || request.offline();

        // Stage 2 & 3: Context generation & BEFORE graph resolution (executed ONCE).
        reportStageAndCheckCancel(listener, "ORIGINAL_GRAPH_RESOLUTION", 15);
        long s2 = now();
        DependencyGraphResponse beforeGraphs = contextGraphApiService.resolveGraphs(new DependencyGraphRequest(
                originalSnapshot.project().repositoryUrl(),
                originalInputs,
                request.jdkVersions(),
                request.operatingSystems(),
                request.userProperties(),
                request.explicitlyActiveProfiles(),
                request.explicitlyInactiveProfiles(),
                request.projectDirectory(),
                offline,
                resolvedRepoPathString,
                request.maxContexts()
        ));
        allDiagnostics.addAll(beforeGraphs.diagnostics());

        List<String> contextIds = beforeGraphs.contexts().stream()
                .map(ContextGraphResponse::contextId)
                .toList();
        BuildContextSummaryResponse contextSummary = new BuildContextSummaryResponse(
                beforeGraphs.summary().totalContexts(),
                beforeGraphs.maxContextsLimit(),
                beforeGraphs.truncated(),
                contextIds
        );

        AnalysisStageStatus beforeStatus = classifyGraphStageStatus(beforeGraphs);
        stages.add(new StageExecutionRecord(
                "ORIGINAL_GRAPH_RESOLUTION",
                beforeStatus,
                elapsedMs(s2),
                "Resolved " + beforeGraphs.summary().totalContexts() + " context(s) and "
                        + beforeGraphs.summary().totalModules() + " module graph(s)."
        ));

        // Stage 4: Isolated upgrade application & AFTER graph resolution (executed ONCE).
        reportStageAndCheckCancel(listener, "UPGRADE_SIMULATION", 30);
        long s4 = now();
        MavenPomVersionUpdater.UpdateResult updateResult = pomVersionUpdater.applyUpgrades(
                originalSnapshot.files(),
                request.upgrades(),
                localRepoPath
        );
        List<AppliedUpgradeResponse> upgradeResults = updateResult.upgradeResults();
        int appliedCount = countUpgradeStatus(upgradeResults, UpgradeApplicationStatus.APPLIED);
        int ambiguousCount = countUpgradeStatus(upgradeResults, UpgradeApplicationStatus.AMBIGUOUS);
        int unsupportedCount = countUpgradeStatus(upgradeResults, UpgradeApplicationStatus.UNSUPPORTED);
        int notFoundCount = countUpgradeStatus(upgradeResults, UpgradeApplicationStatus.NOT_FOUND);
        int unchangedCount = countUpgradeStatus(upgradeResults, UpgradeApplicationStatus.UNCHANGED);

        DependencyGraphResponse afterGraphs;
        if (appliedCount > 0) {
            List<BuildFileInput> upgradedInputs = toBuildFileInputs(updateResult.updatedBuildFiles());
            afterGraphs = contextGraphApiService.resolveGraphs(new DependencyGraphRequest(
                    originalSnapshot.project().repositoryUrl(),
                    upgradedInputs,
                    request.jdkVersions(),
                    request.operatingSystems(),
                    request.userProperties(),
                    request.explicitlyActiveProfiles(),
                    request.explicitlyInactiveProfiles(),
                    request.projectDirectory(),
                    offline,
                    resolvedRepoPathString,
                    request.maxContexts()
            ));
            allDiagnostics.addAll(afterGraphs.diagnostics());
        } else {
            afterGraphs = beforeGraphs;
        }

        UpgradeSimulationResponse simulation = assembleSimulationResponse(
                originalSnapshot.project(),
                upgradeResults,
                beforeGraphs,
                afterGraphs,
                appliedCount,
                ambiguousCount,
                unsupportedCount,
                notFoundCount,
                unchangedCount
        );
        AnalysisStageStatus simStageStatus = switch (simulation.simulationStatus()) {
            case "SIMULATED" -> AnalysisStageStatus.SUCCEEDED;
            case "NO_CHANGES" -> AnalysisStageStatus.SUCCEEDED_WITH_WARNINGS;
            case "PARTIAL" -> AnalysisStageStatus.PARTIAL;
            default -> AnalysisStageStatus.FAILED;
        };
        stages.add(new StageExecutionRecord(
                "UPGRADE_SIMULATION",
                simStageStatus,
                elapsedMs(s4),
                "Simulation status: " + simulation.simulationStatus()
                        + " (applied=" + appliedCount + ", ambiguous=" + ambiguousCount
                        + ", unsupported=" + unsupportedCount + ", notFound=" + notFoundCount + ")."
        ));

        // Stage 5: Before/after graph comparison (reusing simulation — no re-resolution).
        reportStageAndCheckCancel(listener, "GRAPH_COMPARISON", 45);
        long s5 = now();
        GraphComparisonResponse comparison = graphComparisonService.compareSimulation(simulation);
        allDiagnostics.addAll(comparison.diagnostics());
        stages.add(new StageExecutionRecord(
                "GRAPH_COMPARISON",
                AnalysisStageStatus.SUCCEEDED,
                elapsedMs(s5),
                "Compared " + comparison.summary().totalContexts() + " context(s) and "
                        + comparison.summary().totalModules() + " module(s)."
        ));

        // Stage 6: Impact signature generation (reusing comparison).
        reportStageAndCheckCancel(listener, "IMPACT_SIGNATURES", 55);
        long s6 = now();
        ImpactSignatureResponse signatures = impactSignatureService.generateFromComparison(comparison);
        allDiagnostics.addAll(signatures.diagnostics());
        stages.add(new StageExecutionRecord(
                "IMPACT_SIGNATURES",
                signatures.summary().unavailableConfidenceContexts() > 0
                        || signatures.summary().partialConfidenceContexts() > 0
                        ? AnalysisStageStatus.SUCCEEDED_WITH_WARNINGS
                        : AnalysisStageStatus.SUCCEEDED,
                elapsedMs(s6),
                "Generated " + signatures.summary().totalContexts() + " signature(s) ("
                        + signatures.summary().distinctFullSignatures() + " distinct FULL)."
        ));

        // Stage 6b: Source-code and structural API compatibility analysis (when analyzers & project directory are available).
        reportStageAndCheckCancel(listener, "SOURCE_AND_API_ANALYSIS", 65);
        long sApi = now();
        ApiCompatibilityAnalysisResult apiCompatibility = runSourceAndApiAnalysis(request, comparison, localRepoPath);
        if (apiCompatibility != null) {
            allDiagnostics.addAll(apiCompatibility.diagnostics());
            AnalysisStageStatus apiStageStatus = switch (apiCompatibility.status()) {
                case "COMPLETED", "NO_VERSION_CHANGES" -> AnalysisStageStatus.SUCCEEDED;
                case "PARTIAL", "NO_SOURCE_FILES", "INSUFFICIENT_EVIDENCE" -> AnalysisStageStatus.SUCCEEDED_WITH_WARNINGS;
                default -> AnalysisStageStatus.SUCCEEDED_WITH_WARNINGS;
            };
            stages.add(new StageExecutionRecord(
                    "SOURCE_AND_API_ANALYSIS",
                    apiStageStatus,
                    elapsedMs(sApi),
                    "API analysis status: " + apiCompatibility.status()
                            + " (confirmedBreaking=" + apiCompatibility.confirmedBreakingCount()
                            + ", potentialBreaking=" + apiCompatibility.potentialBreakingCount()
                            + ", compatible=" + apiCompatibility.compatibleCount()
                            + ", unresolved=" + apiCompatibility.unresolvedCount()
                            + ", insufficient=" + apiCompatibility.insufficientEvidenceCount() + ")."
            ));
        }

        // Stage 7: Coverage-preserving build-context reduction (reusing signatures).
        reportStageAndCheckCancel(listener, "CONTEXT_REDUCTION", 72);
        long s7 = now();
        ContextReductionResponse reduction = contextReductionService.reduceFromSignatures(signatures);
        allDiagnostics.addAll(reduction.diagnostics());
        stages.add(new StageExecutionRecord(
                "CONTEXT_REDUCTION",
                AnalysisStageStatus.SUCCEEDED,
                elapsedMs(s7),
                "Reduced " + reduction.summary().originalContextCount() + " context(s) to "
                        + reduction.summary().selectedRepresentativeCount() + " representative(s)."
        ));

        // Stage 8: Isolated Docker validation of representative contexts (using already-staged snapshots).
        reportStageAndCheckCancel(listener, "DOCKER_VALIDATION", 82);
        long s8 = now();
        ValidationResponse validation = runRepresentativeValidation(
                request,
                originalSnapshot.files(),
                updateResult.updatedBuildFiles(),
                localRepoPath,
                reduction,
                listener
        );
        allDiagnostics.addAll(validation.diagnostics());
        AnalysisStageStatus valStageStatus = switch (validation.overallStatus()) {
            case "COMPLETED" -> AnalysisStageStatus.SUCCEEDED;
            case "PARTIAL" -> AnalysisStageStatus.PARTIAL;
            case "INFRASTRUCTURE_FAILED", "CANCELLED" -> AnalysisStageStatus.FAILED;
            default -> AnalysisStageStatus.PARTIAL;
        };
        stages.add(new StageExecutionRecord(
                "DOCKER_VALIDATION",
                valStageStatus,
                elapsedMs(s8),
                "Validation status: " + validation.overallStatus()
                        + " (representatives=" + validation.summary().validatedRepresentativeContexts()
                        + ", passed=" + validation.summary().passedRepresentatives()
                        + ", regressions=" + validation.summary().regressionCount()
                        + ", inconclusive=" + validation.summary().inconclusiveCount() + ")."
        ));

        // Stage 9: Evidence-based risk assessment (reusing comparison, signatures, validation, API compatibility).
        reportStageAndCheckCancel(listener, "RISK_ASSESSMENT", 92);
        long s9 = now();
        UpgradeRiskAssessment risk = riskAssessor.assess(comparison, signatures, validation, apiCompatibility);
        allDiagnostics.addAll(risk.diagnostics());
        stages.add(new StageExecutionRecord(
                "RISK_ASSESSMENT",
                AnalysisStageStatus.SUCCEEDED,
                elapsedMs(s9),
                "Assessed risk as " + risk.riskCategory()
                        + " (confidence=" + risk.confidence() + ")."
        ));

        AnalysisOverallStatus overallStatus = determineOverallStatus(stages, simulation, validation);

        AnalysisResponse response = new AnalysisResponse(
                analysisId,
                overallStatus,
                originalSnapshot.project(),
                upgradeResults,
                contextSummary,
                comparison,
                signatures,
                reduction,
                validation,
                risk,
                risk.positiveEvidence(),
                risk.negativeEvidence(),
                risk.unverifiedAreas(),
                List.copyOf(stages),
                List.copyOf(allDiagnostics),
                AnalysisResponse.DEFAULT_COMPATIBILITY_NOTE,
                apiCompatibility
        );

        if (persistenceService != null) {
            reportStageAndCheckCancel(listener, "PERSISTENCE", 98);
            persistenceService.save(response, ownerUserId, request.snapshotId(), request.upgradedSnapshotId());
        }

        listener.onStage("COMPLETED", 100);
        return response;
    }

    private void reportStageAndCheckCancel(AnalysisProgressListener listener, String stage, int percent) {
        if (listener.isCancellationRequested()) {
            throw new JobCancelledException("Analysis job cancelled before stage " + stage + ".");
        }
        listener.onStage(stage, percent);
    }

    private ApiCompatibilityAnalysisResult runSourceAndApiAnalysis(
            ValidationRequest request,
            GraphComparisonResponse comparison,
            Path localRepoPath
    ) {
        if (sourceCodeAnalyzer == null || apiUsageAnalyzer == null) {
            return null;
        }
        String projectDir = request.projectDirectory();
        if (projectDir == null || projectDir.isBlank()) {
            return null;
        }
        Path projectPath = Path.of(projectDir.trim()).toAbsolutePath().normalize();
        SourceCodeAnalysisResult sourceResult = sourceCodeAnalyzer.analyzeProject(projectPath);

        Path effectiveLocalRepo = localRepoPath != null
                ? localRepoPath
                : Path.of(System.getProperty("user.home"), ".m2", "repository").toAbsolutePath().normalize();
        boolean offline = Boolean.TRUE.equals(request.offline());
        MavenResolverConfiguration resolverConfig = offline
                ? MavenResolverConfiguration.offline(effectiveLocalRepo)
                : MavenResolverConfiguration.mavenCentral(effectiveLocalRepo);

        ApiCompatibilityAnalysisResult apiResult = apiUsageAnalyzer.analyze(sourceResult, comparison, resolverConfig);
        if (!sourceResult.diagnostics().isEmpty()) {
            List<DiagnosticResponse> merged = new ArrayList<>(sourceResult.diagnostics());
            merged.addAll(apiResult.diagnostics());
            return new ApiCompatibilityAnalysisResult(
                    apiResult.status(),
                    apiResult.analyzedDependencies(),
                    apiResult.sourceFilesAnalyzed(),
                    apiResult.findings(),
                    apiResult.confirmedBreakingCount(),
                    apiResult.potentialBreakingCount(),
                    apiResult.compatibleCount(),
                    apiResult.unresolvedCount(),
                    apiResult.insufficientEvidenceCount(),
                    merged
            );
        }
        return apiResult;
    }

    private ValidationResponse runRepresentativeValidation(
            ValidationRequest request,
            List<BuildFileContent> originalSnapshot,
            List<BuildFileContent> upgradedSnapshot,
            Path localRepoPath,
            ContextReductionResponse reduction,
            AnalysisProgressListener listener
    ) {
        boolean offline = Boolean.TRUE.equals(request.offline());
        ValidationResourceLimits limits = request.limits() == null
                ? ValidationResourceLimits.defaults(offline)
                : request.limits().withDefaults(offline);
        List<ValidationStage> validationStages = (request.stages() == null || request.stages().isEmpty())
                ? DEFAULT_STAGES
                : List.copyOf(request.stages());

        List<RepresentativeValidationResult> repResults = new ArrayList<>();
        List<ContextValidationTrace> traces = new ArrayList<>();
        int passed = 0, regressions = 0, preExisting = 0, inconclusive = 0;
        int infraFail = 0, timedOut = 0, cancelled = 0;

        for (RepresentativeContextGroup group : reduction.groups()) {
            if (listener.isCancellationRequested()) {
                throw new JobCancelledException("Analysis job cancelled before validating context " + group.representativeContextId() + ".");
            }
            ValidationEvidence orig = validationRunner.runValidation(
                    SnapshotKind.ORIGINAL, group.representativeContext(),
                    originalSnapshot, localRepoPath, validationStages, limits,
                    listener::onContainerStarted, listener::onContainerFinished
            );
            if (listener.isCancellationRequested()) {
                throw new JobCancelledException("Analysis job cancelled during validation of context " + group.representativeContextId() + ".");
            }
            ValidationEvidence upg = validationRunner.runValidation(
                    SnapshotKind.UPGRADED, group.representativeContext(),
                    upgradedSnapshot, localRepoPath, validationStages, limits,
                    listener::onContainerStarted, listener::onContainerFinished
            );

            String outcome = classifyPairOutcome(orig.status(), upg.status());
            if (orig.status() == ValidationResultStatus.INFRASTRUCTURE_FAILED
                    || upg.status() == ValidationResultStatus.INFRASTRUCTURE_FAILED) infraFail++;
            if (orig.status() == ValidationResultStatus.TIMED_OUT
                    || upg.status() == ValidationResultStatus.TIMED_OUT) timedOut++;
            if (orig.status() == ValidationResultStatus.CANCELLED
                    || upg.status() == ValidationResultStatus.CANCELLED) cancelled++;

            switch (outcome) {
                case "PASSED" -> passed++;
                case "REGRESSION_DETECTED" -> regressions++;
                case "PRE_EXISTING_FAILURE" -> preExisting++;
                default -> inconclusive++;
            }

            repResults.add(new RepresentativeValidationResult(
                    group.groupId(), group.representativeContextId(),
                    group.representedContextIds(), group.signatureHash(),
                    group.confidence(), orig, upg, outcome
            ));

            for (String ctxId : group.representedContextIds()) {
                traces.add(new ContextValidationTrace(
                        ctxId, group.groupId(), group.representativeContextId(),
                        group.confidence(), outcome, orig.status(), upg.status()
                ));
            }
        }

        traces.sort(Comparator.comparing(ContextValidationTrace::originalContextId));

        String overall;
        if (repResults.isEmpty()) {
            overall = "COMPLETED";
        } else if (cancelled == repResults.size() && inconclusive == repResults.size()) {
            overall = "CANCELLED";
        } else if (infraFail == repResults.size() && inconclusive == repResults.size()) {
            overall = "INFRASTRUCTURE_FAILED";
        } else if (inconclusive > 0) {
            overall = "PARTIAL";
        } else {
            overall = "COMPLETED";
        }

        ValidationSummaryResponse summary = new ValidationSummaryResponse(
                reduction.summary().originalContextCount(),
                repResults.size(), passed, regressions, preExisting,
                inconclusive, infraFail, timedOut, cancelled
        );

        return new ValidationResponse(
                reduction.project(), overall, summary,
                List.copyOf(repResults), List.copyOf(traces),
                List.of(), ValidationResponse.DEFAULT_COMPATIBILITY_NOTE
        );
    }

    private UpgradeSimulationResponse assembleSimulationResponse(
            ProjectInfoResponse project,
            List<AppliedUpgradeResponse> upgradeResults,
            DependencyGraphResponse beforeGraphs,
            DependencyGraphResponse afterGraphs,
            int appliedCount,
            int ambiguousCount,
            int unsupportedCount,
            int notFoundCount,
            int unchangedCount
    ) {
        Map<String, ContextGraphResponse> afterById = new LinkedHashMap<>();
        for (ContextGraphResponse after : afterGraphs.contexts()) {
            afterById.put(after.contextId(), after);
        }
        List<ContextBeforeAfterResponse> pairs = new ArrayList<>();
        for (ContextGraphResponse before : beforeGraphs.contexts()) {
            pairs.add(new ContextBeforeAfterResponse(
                    before.contextId(), before.jdkVersion(), before.operatingSystem(),
                    before.userProperties(), before.activeProfiles(), before.inactiveProfiles(),
                    before, afterById.get(before.contextId())
            ));
        }

        String simStatus;
        if (appliedCount == 0) {
            simStatus = (unchangedCount > 0 && ambiguousCount == 0 && unsupportedCount == 0 && notFoundCount == 0)
                    ? "NO_CHANGES"
                    : "FAILED";
        } else if (ambiguousCount > 0 || unsupportedCount > 0 || notFoundCount > 0
                || afterGraphs.summary().partialGraphs() > 0
                || afterGraphs.summary().failedGraphs() > 0) {
            simStatus = "PARTIAL";
        } else {
            simStatus = "SIMULATED";
        }

        UpgradeSimulationSummaryResponse summary = new UpgradeSimulationSummaryResponse(
                upgradeResults.size(), appliedCount, ambiguousCount, unsupportedCount,
                notFoundCount, unchangedCount, pairs.size(),
                beforeGraphs.summary().completeGraphs(),
                beforeGraphs.summary().partialGraphs(),
                beforeGraphs.summary().failedGraphs(),
                afterGraphs.summary().completeGraphs(),
                afterGraphs.summary().partialGraphs(),
                afterGraphs.summary().failedGraphs()
        );

        return new UpgradeSimulationResponse(
                project, simStatus, summary, upgradeResults,
                List.copyOf(pairs), List.of(),
                UpgradeSimulationResponse.DEFAULT_COMPATIBILITY_NOTE
        );
    }

    private AnalysisOverallStatus determineOverallStatus(
            List<StageExecutionRecord> stages,
            UpgradeSimulationResponse simulation,
            ValidationResponse validation
    ) {
        if ("FAILED".equals(simulation.simulationStatus())) {
            return AnalysisOverallStatus.FAILED;
        }
        boolean anyFailed = stages.stream().anyMatch(s -> s.status() == AnalysisStageStatus.FAILED);
        boolean anyPartial = stages.stream().anyMatch(s -> s.status() == AnalysisStageStatus.PARTIAL);
        boolean anyWarning = stages.stream().anyMatch(s -> s.status() == AnalysisStageStatus.SUCCEEDED_WITH_WARNINGS);
        if (anyFailed || anyPartial || "PARTIAL".equals(validation.overallStatus())
                || "INFRASTRUCTURE_FAILED".equals(validation.overallStatus())) {
            return AnalysisOverallStatus.PARTIALLY_COMPLETED;
        }
        if (anyWarning) {
            return AnalysisOverallStatus.COMPLETED_WITH_WARNINGS;
        }
        return AnalysisOverallStatus.COMPLETED;
    }

    private AnalysisStageStatus classifyGraphStageStatus(DependencyGraphResponse graphs) {
        if (graphs.summary().failedGraphs() > 0 && graphs.summary().completeGraphs() == 0) {
            return AnalysisStageStatus.FAILED;
        }
        if (graphs.summary().partialGraphs() > 0 || graphs.summary().failedGraphs() > 0) {
            return AnalysisStageStatus.PARTIAL;
        }
        if (graphs.truncated()) {
            return AnalysisStageStatus.SUCCEEDED_WITH_WARNINGS;
        }
        return AnalysisStageStatus.SUCCEEDED;
    }

    private String classifyPairOutcome(ValidationResultStatus original, ValidationResultStatus upgraded) {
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

    private int countUpgradeStatus(List<AppliedUpgradeResponse> list, UpgradeApplicationStatus status) {
        return (int) list.stream().filter(u -> u.status() == status).count();
    }

    private LoadedSnapshot loadSnapshotOnce(ValidationRequest request)
            throws IOException, InterruptedException {
        boolean hasRepoUrl = request.repositoryUrl() != null && !request.repositoryUrl().isBlank();
        boolean hasBuildFiles = request.buildFiles() != null && !request.buildFiles().isEmpty();
        if (!hasRepoUrl && !hasBuildFiles) {
            throw new IllegalArgumentException("Either repositoryUrl or a non-empty buildFiles list is required.");
        }
        if (hasBuildFiles) {
            List<BuildFileContent> files = new ArrayList<>();
            for (BuildFileInput input : request.buildFiles()) {
                Path rel = Path.of(input.filePath()).normalize();
                if (rel.isAbsolute() || rel.startsWith("..") || rel.getFileName() == null) {
                    throw new IllegalArgumentException("filePath must be a safe relative path: " + input.filePath());
                }
                String fileName = rel.getFileName().toString();
                if (!"pom.xml".equals(fileName)) {
                    throw new IllegalArgumentException("Only Maven pom.xml files are supported: " + input.filePath());
                }
                String normalized = rel.toString().replace('\\', '/');
                DependencyFileRole role = "pom.xml".equals(normalized)
                        ? DependencyFileRole.ROOT_BUILD
                        : DependencyFileRole.MODULE_BUILD;
                files.add(new BuildFileContent(fileName, normalized, BuildTool.MAVEN, role, input.content()));
            }
            ProjectInfoResponse info = new ProjectInfoResponse(
                    hasRepoUrl ? DependencyContextGraphApiService.sanitize(request.repositoryUrl().trim()) : null,
                    null
            );
            return new LoadedSnapshot(info, List.copyOf(files));
        }

        String trimmedUrl = request.repositoryUrl().trim();
        RepositorySnapshot snapshot = gitHubService.getRepositorySnapshot(trimmedUrl);
        List<BuildFileContent> discovered = dependencyDiscoveryService.discoverBuildFiles(trimmedUrl);
        if (discovered.isEmpty()) {
            throw new IllegalArgumentException("No Maven build files found in repository: "
                    + DependencyContextGraphApiService.sanitize(trimmedUrl));
        }
        ProjectInfoResponse info = new ProjectInfoResponse(
                DependencyContextGraphApiService.sanitize(trimmedUrl),
                snapshot == null ? null : snapshot.commitSha()
        );
        return new LoadedSnapshot(info, List.copyOf(discovered));
    }

    private List<BuildFileInput> toBuildFileInputs(List<BuildFileContent> files) {
        return files.stream()
                .filter(f -> f.buildTool() == BuildTool.MAVEN)
                .map(f -> new BuildFileInput(f.filePath(), f.content()))
                .toList();
    }

    private long now() {
        return System.nanoTime();
    }

    private long elapsedMs(long startNs) {
        return (System.nanoTime() - startNs) / 1_000_000;
    }

    private record LoadedSnapshot(
            ProjectInfoResponse project,
            List<BuildFileContent> files
    ) {
    }
}
