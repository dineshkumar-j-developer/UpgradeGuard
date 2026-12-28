# Before/After Dependency Graph Comparison API

This document describes the deterministic before/after Maven dependency graph comparison milestone exposed at `POST /api/impact/compare`.

> **Compatibility Disclaimer:** Graph comparison reports structural dependency graph differences only. It does **not** determine source, binary, or runtime compatibility.

## Components

- `GraphComparisonController` (`POST /api/impact/compare`) — thin controller accepting `UpgradeSimulationRequest`.
- `GraphComparisonService` — reuses `UpgradeSimulationService.simulate(...)` and `DependencyGraphComparator` without duplicating simulation or resolution logic.
- `DependencyGraphComparator` — deterministic comparator supporting both domain models (`ContextDependencyGraph`) and API DTOs (`ContextGraphResponse`).

## Change Classifications (`DependencyChangeType`)

| Type | Meaning |
|---|---|
| `ADDED` | Dependency appears in the after graph but not in the before graph |
| `REMOVED` | Dependency absent in the after graph (**only** when both graphs are `COMPLETE`) |
| `MISSING_IN_INCOMPLETE_GRAPH` | Dependency absent in an incomplete (`PARTIAL`) after graph; **never** misreported as confirmed `REMOVED` |
| `VERSION_CHANGED` | Resolved version changed for the same `versionlessKey` |
| `SCOPE_CHANGED` | Resolved scope changed |
| `RELATIONSHIP_CHANGED` | Direct↔transitive depth change, optionality change, or edge added/removed |
| `EXCLUSION_CHANGED` | Exclusion list changed on an edge between the same endpoints |
| `NEWLY_UNRESOLVED` | Artifact appears in `after.unresolvedArtifacts` but not in `before.unresolvedArtifacts` |
| `NEWLY_RESOLVED` | Artifact appeared in `before.unresolvedArtifacts` and is no longer unresolved in `after` |

## Comparison Confidence (`COMPLETE` / `PARTIAL` / `FAILED`)

- `FULL`: Both before and after graphs have status `COMPLETE`.
- `PARTIAL`: At least one graph is `PARTIAL` (neither is `FAILED`). Missing nodes are classified as `MISSING_IN_INCOMPLETE_GRAPH` with a `WARNING` diagnostic.
- `UNAVAILABLE`: Either graph is `FAILED`. Only unresolved-artifact changes are reported; node additions and removals are suppressed with a `WARNING` diagnostic.

## Endpoint

`POST /api/impact/compare`

Accepts the same JSON payload as `POST /api/upgrades/simulate`. Returns:
- `project`
- `simulationStatus`
- `summary` (counts for contexts, modules, and every `DependencyChangeType`)
- `upgrades` (per-proposal outcomes from `UpgradeSimulationService`)
- `contexts[]` (sorted by `contextId`, with per-module `moduleComparisons[]` sorted by `sourceFile` and `changes[]` deterministically sorted)
- `diagnostics[]`
- `compatibilityNote`

## Limitations

- Does **not** implement impact signatures, representative context selection, Docker validation, or risk scoring.
- Does not infer compatibility from graph comparison alone.
