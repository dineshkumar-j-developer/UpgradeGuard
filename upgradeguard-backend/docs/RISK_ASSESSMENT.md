# Evidence-Based Upgrade Risk Assessment API

This document describes the transparent, deterministic upgrade risk assessment milestone exposed at `POST /api/risk/assess`.

> **Compatibility Disclaimer:** A `LOW` risk score summarizes available graph comparison, impact signature, and isolated Maven validation evidence only. It does **not** guarantee runtime compatibility.

## Components

- `UpgradeRiskAssessmentController` (`POST /api/risk/assess`) — accepts `ValidationRequest`.
- `UpgradeRiskAssessmentOrchestrationService` — reuses `GraphComparisonService`, `ImpactSignatureService`, `ValidationOrchestrationService`, and `UpgradeRiskAssessor`.
- `UpgradeRiskAssessor` — pure, deterministic scoring and explanation engine.

## Scoring Formula (0–100, normalized)

Each factor computes `contribution = min(cap, count * unitWeight)`. Total raw score is clamped to `[0, 100]`.

### Structural Graph Change Weights
| Factor | Unit Weight | Cap |
|---|---|---|
| `VERSION_CHANGED` | 5 | 20 |
| `ADDED` | 4 | 16 |
| `REMOVED` | 10 | 30 |
| `SCOPE_CHANGED` | 6 | 18 |
| `RELATIONSHIP_CHANGED` | 3 | 12 |
| `EXCLUSION_CHANGED` | 4 | 12 |
| `NEWLY_UNRESOLVED` | 25 | 50 |

`MISSING_IN_INCOMPLETE_GRAPH` is **not** scored as removal; it is reported under `unverifiedAreas`.

### Isolated Validation Regression Weights (only when original `PASSED`)
| Outcome | Weight | Minimum Category |
|---|---|---|
| `COMPILATION_FAILED` | 65 | `CRITICAL` |
| `DEPENDENCY_RESOLUTION_FAILED` | 55 | `HIGH` |
| `TEST_FAILED` | 50 | `HIGH` |

`TIMED_OUT`, `INFRASTRUCTURE_FAILED`, and `CANCELLED` add **0** incompatibility points and are recorded under `unverifiedAreas`.

### Structural API Compatibility Weights (optional, when `ApiCompatibilityAnalysisResult` is supplied)
| Factor | Unit Weight | Cap | Minimum Category |
|---|---|---|---|
| `API_CONFIRMED_BREAKING_CHANGE` | 30 | 60 | `HIGH` |
| `API_POTENTIAL_BREAKING_CHANGE` | 12 | 24 | — |

`UNRESOLVED` and `INSUFFICIENT_EVIDENCE` API findings add **0** incompatibility points and are recorded under `unverifiedAreas` (`INSUFFICIENT_EVIDENCE` downgrades `HIGH` confidence to `MEDIUM`). See [SOURCE_AND_API_ANALYSIS.md](SOURCE_AND_API_ANALYSIS.md) for details.

## Risk Categories & Thresholds

- `LOW`: score `0..19` (with sufficient evidence)
- `MEDIUM`: score `20..44`
- `HIGH`: score `45..69` (or confirmed `TEST_FAILED` / `DEPENDENCY_RESOLUTION_FAILED` / `NEWLY_UNRESOLVED`)
- `CRITICAL`: score `70..100` (or confirmed `COMPILATION_FAILED`)
- `INSUFFICIENT_EVIDENCE`: `score = null`; assigned when comparison is `UNAVAILABLE`, or when validation is missing/inconclusive/non-conclusive and no confirmed failure occurred.

## Confidence Rules

- `HIGH`: `FULL` comparison confidence and conclusive validation (`PASSED` or confirmed regression).
- `MEDIUM`: `PARTIAL` comparison confidence or partial validation coverage.
- `LOW`: `UNAVAILABLE` comparison confidence or missing/inconclusive validation.

Project-level aggregation preserves worst-case `HIGH`/`CRITICAL` context risk so high-risk individual contexts are never masked.
