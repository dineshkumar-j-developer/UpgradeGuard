# Coverage-Preserving Build-Context Reduction API

This document describes the deterministic build-context reduction milestone exposed at `POST /api/impact/reduce`.

> **Compatibility Disclaimer:** Coverage-preserving build-context reduction groups contexts solely by identical `FULL`-confidence structural impact signatures. Reduced representative contexts do **not** guarantee runtime compatibility.

## Components

- `ContextReductionController` (`POST /api/impact/reduce`) — accepts `UpgradeSimulationRequest`.
- `ContextReductionService` — reuses `ImpactSignatureService.simulateAndGenerate(...)` and `BuildContextReducer`.
- `BuildContextReducer` — pure, deterministic grouping and representative selection engine.

## Grouping & Retention Rules

1. **`FULL` + `comparable == true` signatures**: grouped by `signatureHash` using a `TreeMap` so ordering never depends on input collection order.
2. **`PARTIAL` and `UNAVAILABLE` signatures (or `comparable == false`)**: **never** grouped together, even when their hashes match. Each is retained as its own individual validation candidate with `grouped = false`.
3. Every original context ID is accounted for **exactly once** across `groups[].representedContextIds`.

## Deterministic Representative Selection

Within each `FULL` equivalence group, members are sorted by:
1. `userProperties.size()` ascending
2. `activeProfiles.size()` ascending
3. `jdkVersion` ascending
4. `operatingSystem` (`family|name|arch|version`) ascending
5. `contextId` ascending

The first member after sorting is selected as `representativeContext`. Final groups are sorted by `representativeContextId` and assigned sequential IDs (`grp-1`, `grp-2`, ...).

## Endpoint

`POST /api/impact/reduce`

Accepts the same JSON payload as `POST /api/upgrades/simulate`, `POST /api/impact/compare`, and `POST /api/impact/signatures`.

Returns:
- `project`
- `simulationStatus`
- `summary`: `originalContextCount`, `selectedRepresentativeCount`, `reducedContextCount`, `equivalentGroupCount`, `nonComparableContextCount`, `coveredContextCount`, `allContextsCovered`, `reductionRatio`
- `groups[]`: `groupId`, `representativeContextId`, `representativeContext`, `representedContextIds`, `representedCount`, `grouped`, `signatureHash`, `confidence`, `reason`
- `diagnostics[]`
- `compatibilityNote`

## Limitations

- Does **not** implement Docker validation or risk scoring (reserved for subsequent milestones).
- Reduction preserves structural impact-signature coverage only, not guaranteed runtime equivalence.
