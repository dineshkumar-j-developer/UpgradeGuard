# End-to-End Upgrade Analysis Orchestration API

This document describes the unified single-pass UpgradeGuard analysis pipeline exposed at `POST /api/analysis/run`.

## Single-Pass Execution Flow

`AnalysisOrchestrationService` passes intermediate results directly between stages so repository retrieval, upgrade simulation, and graph resolution each execute **exactly once**:

1. `DISCOVERY` — loads original Maven POM snapshot once (from `buildFiles` or `GitHubService` + `DependencyDiscoveryService`).
2. `ORIGINAL_GRAPH_RESOLUTION` — generates contexts and resolves `BEFORE` dependency graphs once via `DependencyContextGraphApiService`.
3. `UPGRADE_SIMULATION` — applies proposals once to an isolated working copy via `MavenPomVersionUpdater` and resolves `AFTER` graphs once (skipped if no upgrades were applied).
4. `GRAPH_COMPARISON` — calls `GraphComparisonService.compareSimulation(simulation)`.
5. `IMPACT_SIGNATURES` — calls `ImpactSignatureService.generateFromComparison(comparison)`.
6. `SOURCE_AND_API_ANALYSIS` — (optional, runs when `projectDirectory` and analyzers are available) calls `SourceCodeAnalyzer` + `ApiUsageAnalyzer` to compare AST source references against original/upgraded JAR bytecode metadata.
7. `CONTEXT_REDUCTION` — calls `ContextReductionService.reduceFromSignatures(signatures)`.
8. `DOCKER_VALIDATION` — runs `DockerMavenValidationRunner` directly for each representative context using the already-loaded `ORIGINAL` and `UPGRADED` snapshots, tracing every original context ID back to its representative outcome.
9. `RISK_ASSESSMENT` — calls `UpgradeRiskAssessor.assess(comparison, signatures, validation, apiCompatibility)`.

## Overall Analysis Statuses (`AnalysisOverallStatus`)

- `COMPLETED`: All stages succeeded with no partial/warning/failure conditions.
- `COMPLETED_WITH_WARNINGS`: All stages completed, with warnings (e.g., `NO_CHANGES`, context truncation, or `PARTIAL`/`UNAVAILABLE` signature confidence).
- `PARTIALLY_COMPLETED`: One or more stages were `PARTIAL` or `FAILED` (e.g., missing upgraded artifact, Docker infrastructure failure, or timeout).
- `FAILED`: Upgrade simulation failed outright (no proposals could be applied).

An HTTP `200 OK` response does **not** imply the analysis completed cleanly; callers must inspect `overallStatus` and `stageExecutions[]`.

## Endpoint

`POST /api/analysis/run`

Accepts `ValidationRequest` and returns `AnalysisResponse` containing:
- `analysisId`
- `overallStatus`
- `project` (`repositoryUrl`, `commitSha`)
- `upgrades[]`
- `contextSummary` (`totalContexts`, `maxContextsLimit`, `truncated`, `contextIds`)
- `graphComparison`
- `impactSignatures`
- `contextReduction`
- `validation`
- `riskAssessment`
- `positiveEvidence`, `negativeEvidence`, `unverifiedAreas`
- `stageExecutions[]`
- `diagnostics[]`
- `compatibilityNote`

## Limitations

- Live Docker validation requires a running Docker daemon.
- Analysis results do not guarantee runtime compatibility.
- Persistence and frontend integration are outside the scope of this backend orchestration milestone.
