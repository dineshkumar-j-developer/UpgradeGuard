# Configuration-Specific Impact Signatures API

This document describes the deterministic SHA-256 impact signature milestone exposed at `POST /api/impact/signatures`.

> **Compatibility Disclaimer:** Impact signatures capture deterministic structural dependency-graph changes only. Matching signatures do **not** prove source, binary, or runtime compatibility.

## Components

- `ImpactSignatureController` (`POST /api/impact/signatures`) — accepts `UpgradeSimulationRequest`.
- `ImpactSignatureService` — reuses `GraphComparisonService.simulateAndCompare(...)` and `ImpactSignatureGenerator`.
- `ImpactSignatureGenerator` — canonicalizes module/context graph comparison results and computes UTF-8 `SHA-256` digests (64-char lowercase hex).

## Canonicalization & Ordering Rules

1. **Module level (`ModuleImpactSignature`)**:
   - Each `DependencyChangeResponse` is mapped to an immutable `ImpactSignatureEntry` (excluding free-text `detail` wording).
   - `beforeExclusions` and `afterExclusions` lists are sorted alphabetically.
   - Entries are sorted across all structural fields and deduplicated.
   - Canonical payload uses length-prefixed encoding (`schema=v1;field=len:value;...`) to eliminate delimiter-collision ambiguity.
   - Includes `sourceFile`, `module`, `confidence`, `beforeStatus`, `afterStatus`, and all canonical entries.
2. **Context level (`ImpactSignature`)**:
   - Module signatures are sorted by `(sourceFile, module, signatureHash)`.
   - Canonical payload includes `confidence`, `beforeStatus`, `afterStatus`, and each module's `(sourceFile, module, confidence, signatureHash)`.
   - Context IDs and JDK/OS labels are intentionally excluded from the hash so different build contexts with identical structural impacts share the same signature hash (when both have `FULL` confidence).

## Confidence Preservation

- `FULL`: `comparable = true`. Counted in `summary.distinctFullSignatures`.
- `PARTIAL`: `comparable = false`. Never hashes identically to `FULL` because `confidence` and statuses are part of the canonical payload.
- `UNAVAILABLE`: `comparable = false`. Never hashes identically to `FULL` or `PARTIAL`.

## Endpoint

`POST /api/impact/signatures`

Accepts the same request JSON as `POST /api/upgrades/simulate` and `POST /api/impact/compare`.

Returns:
- `project`
- `simulationStatus`
- `summary`: `totalContexts`, `distinctFullSignatures`, `fullConfidenceContexts`, `partialConfidenceContexts`, `unavailableConfidenceContexts`, `changedContexts`, `unchangedContexts`, `totalModuleSignatures`
- `signatures[]`: per-context `ImpactSignature` with `signatureHash`, `confidence`, `comparable`, `moduleSignatures[]`, and `canonicalPayload`
- `diagnostics[]`
- `compatibilityNote`

## Limitations

- Does **not** perform representative context selection, build-context reduction, Docker validation, or risk scoring.
- Matching signatures indicate identical structural graph diffs only, not runtime compatibility.
