# ADR-009: Impact-Analysis Methodology, Confidence Semantics, and Limitations

- **Status:** Proposed (Requires Team Approval)
- **Date:** 2027-01-01
- **Owner:** Member 1 (Backend & Analysis Engine)
- **Reviewers:** Member 3 (Infrastructure, Security & QA), Member 2 (Frontend & UX)
- **Related Tasks:** UG-025 (this ADR), UG-026, UG-027, UG-028, UG-029, UG-030
- **Related ADRs:** ADR-005 (Dependency Graph Persistence), ADR-006 (Secure Docker Worker Isolation), ADR-007 (Maven-First MVP Scope)

## Context
UpgradeGuard already includes structural dependency comparison (`DependencyGraphComparator`), SHA-256 impact signatures (`ImpactSignatureGenerator`), coverage-preserving build-context reduction (`BuildContextReducer`), and structural risk scoring (`UpgradeRiskAssessor`). However, semantic API compatibility and consumer source-code usage analyzers (`ApiUsageAnalyzer`, `SourceCodeAnalyzer`, and `ImpactMapper`) are currently empty placeholder classes, and there is a terminology mismatch across the existing code:

- `com.upgradeguard.impact.signature.dto.ImpactSignature.confidence` and `DependencyGraphComparator` emit graph completeness states: `FULL`, `PARTIAL`, and `UNAVAILABLE`.
- `com.upgradeguard.impact.risk.dto.ConfidenceLevel` currently defines only `HIGH`, `MEDIUM`, and `LOW` (missing `UNKNOWN`).
- `com.upgradeguard.impact.risk.dto.RiskCategory` defines `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`, and `INSUFFICIENT_EVIDENCE`.

Before implementing UG-026 (impact signature persistence), UG-027 (Java API compatibility analysis), and UG-028 (source-code usage mapping), UpgradeGuard needs a single, unambiguous methodology governing impact dimensions, confidence semantics, risk separation, missing/partial evidence handling, and known limitations.

## Problem
Without a formal methodology:
1. Missing, unresolved, or failed analysis outputs could be misread as "no impact" or silently collapsed into `LOW` risk.
2. Existing `FULL` / `PARTIAL` / `UNAVAILABLE` signature states and `HIGH` / `MEDIUM` / `LOW` / `UNKNOWN` confidence levels could diverge across backend services and frontend badges (UG-029).
3. Developers and users could over-trust static analysis signals that do not cover runtime reflection, dynamic classloading, or isolated build execution (which remains disabled until ADR-006 security gates pass).

## Options Considered
1. **Single collapsed score (0–100) without separate confidence:** Rejected. Hides whether a low score came from verified compatibility or from missing/failed analysis.
2. **Binary Compatible / Incompatible classification:** Rejected. Fails to represent partial evidence, transitive uncertainty, or unavailable metadata/bytecode.
3. **Multi-dimensional evidence model with orthogonal Risk Category and Confidence Level (Recommended):** Separates *what risk evidence was observed* from *how complete and trustworthy that evidence is*, and explicitly represents `UNKNOWN` confidence and `INSUFFICIENT_EVIDENCE` risk.

## Recommended Decision
Adopt **Option 3**: a five-dimension, evidence-based impact-analysis methodology with explicit, non-collapsible `UNKNOWN` semantics.

### 1. Impact Dimensions
Every upgrade impact assessment evaluates five distinct dimensions, each recorded with its own evidence and status:

| Dimension | Primary Signal | Current Codebase State |
| :--- | :--- | :--- |
| **1. Dependency Graph Changes** | Version updates, additions, removals, scope changes, direct/transitive relationship shifts, exclusion changes, newly unresolved artifacts. | Implemented (`DependencyGraphComparator`, `DependencyGraphV1Service`, UG-019/UG-020). |
| **2. Java API Compatibility** | Binary and source compatibility diffs between baseline and candidate artifact bytecode (removed/renamed public classes, methods, fields, changed signatures, hierarchy changes). | Stub (`ApiUsageAnalyzer.java`); planned for **UG-027** using Revapi or japicmp. |
| **3. Source-Code Usage** | Static references in consumer Java source files (imports, type references, method calls, annotations, inheritance) to changed/breaking symbols. | Stub (`SourceCodeAnalyzer.java`); planned for **UG-028** using JavaParser + Symbol Solver. |
| **4. Transitive Impact** | Dependency path depth, mediation winner/loser changes, and downstream modules affected by a transitive version shift. | Partially implemented (graph paths and `VersionConflict` in UG-019); full cross-module impact mapping planned for **UG-026** / **UG-028**. |
| **5. Validation Evidence** | Real compilation and test outcomes from an isolated build worker (`NOT_REQUESTED`, `NOT_PERFORMED`, `BLOCKED`, `PASSED`, `FAILED`). | Disabled by security gate (`upgradeguard.validation.enabled: false`) per **ADR-006** until sandbox threat tests pass. |

### 2. Confidence Semantics & Evidence Requirements
Confidence measures **completeness and reliability of the underlying evidence**, not upgrade safety.

| Confidence Level | Meaning | Required Evidence |
| :--- | :--- | :--- |
| **`HIGH`** | Evidence is complete, deterministic, and independently corroborated for the evaluated dimension(s). | Graph comparison is `FULL` (no unresolved artifacts in either snapshot), **and** for overall compatibility claims either (a) API diff + resolved source usage succeeded with zero unresolved relevant symbols, or (b) isolated validation conclusively ran and passed. |
| **`MEDIUM`** | Core structural or static evidence succeeded, but one or more corroborating dimensions are partial, unexecuted, or limited by static-analysis heuristics. | Graph comparison is `FULL` without validation/source confirmation, **or** graph comparison is `PARTIAL` with no newly unresolved artifacts and successful metadata/API lookup, **or** source usage resolved primary call sites with minor non-blocking gaps. |
| **`LOW`** | Significant evidence gaps, missing transitive resolution, heuristic-only matching, or tool warnings prevent reliable conclusions, though some partial signal exists. | Multiple unresolved dependencies affect the analyzed module, bytecode diff succeeded with warnings/incomplete classpath, or JavaParser fell back to syntactic-only matching without symbol resolution. |
| **`UNKNOWN`** | Required evidence is missing, failed, skipped, unresolved, or unavailable. **No conclusion about compatibility can be drawn.** | Graph status is `UNAVAILABLE`/`FAILED`, target/baseline JAR or metadata could not be retrieved, API compatibility tool crashed/timed out, symbol solver could not resolve the referenced type, or the analyzer has not yet been implemented for that dimension. |

### 3. Reconciling `FULL` / `PARTIAL` / `UNAVAILABLE` with Confidence Levels
Existing API contracts **must not be silently broken**. The two vocabularies describe complementary layers and map deterministically as follows:

| Existing Signature / Graph State (`ImpactSignature.confidence`) | Semantic Meaning | Mapped Analysis Confidence (`ConfidenceLevel`) | Allowed in Context Reduction (`BuildContextReducer`)? |
| :--- | :--- | :--- | :--- |
| `FULL` | Both before and after dependency graphs resolved completely. | `HIGH` (structural dimension only); overall finding confidence may still be `MEDIUM` or `UNKNOWN` if API/source/validation evidence is missing. | **Yes** — only `FULL` + `comparable == true` signatures may be grouped. |
| `PARTIAL` | At least one snapshot had unresolved artifacts or partial resolution. | `MEDIUM` (if no newly unresolved artifacts) or `LOW` (if newly unresolved artifacts affect the module). | **No** — retained individually. |
| `UNAVAILABLE` | At least one dependency graph failed or comparison could not run. | **`UNKNOWN`** (never `LOW`). | **No** — retained individually. |

> [!IMPORTANT]
> When UG-026+ evolves the API or DTO layer, `ImpactSignature.confidence` (`FULL` / `PARTIAL` / `UNAVAILABLE`) should remain preserved as the **graph completeness state** (or kept intact on existing endpoints), while `ConfidenceLevel` adds `UNKNOWN` additively rather than repurposing `LOW`.

### 4. Risk Categories vs. Confidence Levels
Risk and confidence are **orthogonal axes** and must always be displayed separately:

- **Risk Category (`RiskCategory`):** Describes the *potential severity of observed impact* (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`, `INSUFFICIENT_EVIDENCE`).
- **Confidence Level:** Describes *how much evidence supports that assessment* (`HIGH`, `MEDIUM`, `LOW`, `UNKNOWN`).

| Risk Category | Criteria |
| :--- | :--- |
| **`CRITICAL`** | Confirmed breaking change in actively used public API, newly unresolved required dependency, or isolated validation failure in compilation/core dependency resolution. |
| **`HIGH`** | Major/breaking API change on reachable dependency, significant removed dependency, or multiple compounding structural regressions. |
| **`MEDIUM`** | Minor version or transitive shift with scope/exclusion changes, or API changes with unconfirmed/indirect usage. |
| **`LOW`** | Complete evidence (`HIGH` or `MEDIUM` confidence) showing patch/minor update with no breaking API changes affecting analyzed usages and no newly unresolved dependencies. |
| **`INSUFFICIENT_EVIDENCE`** | Missing, failed, or unavailable evidence prevents classifying risk reliably. |

> [!CAUTION]
> **Non-Negotiable Rule:** `UNKNOWN` confidence **MUST NEVER** be silently converted into `LOW` risk, treated as "no breaking changes found", or displayed as compatible. Whenever required evidence is `UNKNOWN` (and no higher confirmed risk like `CRITICAL`/`HIGH` is already proven by another dimension), the resulting risk category MUST be `INSUFFICIENT_EVIDENCE` (with an explicit diagnostic stating which dimension was unavailable).

### 5. Handling Missing, Partial, Unresolved, and Unavailable Evidence
1. **Unresolved Maven artifacts:** Emit explicit diagnostics, mark graph `complete = false`, downgrade graph completeness to `PARTIAL` or `UNAVAILABLE`, and never report unresolved dependencies as compatible.
2. **Missing/unavailable bytecode or Maven metadata:** Record tool/network failure explicitly as a diagnostic and assign `UNKNOWN` confidence for the API compatibility dimension.
3. **Unresolved JavaParser symbols:** When Symbol Solver cannot resolve a type or method (e.g., missing transitive JAR or generated code), emit `UNKNOWN` confidence for that usage site rather than assuming "unused".
4. **Disabled/blocked build validation:** Per ADR-006, report validation explicitly as `NOT_REQUESTED`, `NOT_PERFORMED`, or `BLOCKED`—never as `PASSED`.
5. **Partial evidence with confirmed breakage:** If one dimension proves breakage (e.g., removed method actively called in source) while another dimension is `UNKNOWN` (e.g., validation not run), surface the confirmed risk (`HIGH`/`CRITICAL`) **and** retain the `UNKNOWN` caveat on the unverified dimension.

### 6. Supported Scope & Known Limitations
**Supported MVP Scope (aligns with ADR-007):**
- Single-module and multi-module Maven projects (`pom.xml`) discovered via GitHub App integration.
- Java 21 target runtime and standard Maven JAR dependencies with concrete versions.
- Deterministic SHA-256 structural impact signatures over canonical graph representations.
- Static Java API bytecode compatibility (UG-027) and static Java source AST/symbol reference scanning (UG-028).

**Known Limitations (Explicitly Out of Scope for MVP):**
- Gradle, sbt, Bazel, and non-JVM ecosystems.
- Dynamic/runtime invocation: reflection (`Class.forName`, `Method.invoke`), Spring XML/property-driven bean wiring, SpEL, bytecode manipulation, CDI/Guice runtime bindings, `ServiceLoader` SPIs.
- Annotation processors, Lombok-generated code, and build-time code generators (e.g., MapStruct, Protobuf, OpenAPI generators).
- Behavioral/semantic breaking changes where method signatures remain identical (e.g., changed return semantics, exception timing, default config values, performance regressions).
- Authenticated/private external Maven repositories (currently limited to configured repository metadata base URL and offline/local fixtures).
- Automated untrusted build execution (disabled by ADR-006 until Docker sandbox threat tests pass).

### 7. False-Positive and False-Negative Considerations
- **False Positives (over-reporting risk):**
  - Breaking API change exists in a dependency JAR, but the consumer never calls the changed symbol. *Mitigation:* Cross-reference API diffs (UG-027) with source usage mapping (UG-028) before escalating risk.
  - Test-only or optional dependencies flagged with the same severity as compile/runtime production dependencies. *Mitigation:* Preserve `scope` and `optional` metadata in risk factors.
  - Transitive conflict already mediated away in the effective graph. *Mitigation:* Evaluate effective post-mediation nodes and paths (UG-019).
- **False Negatives (under-reporting risk):**
  - Behavioral breaking changes with unchanged bytecode signatures. *Mitigation:* Clearly state static-analysis limits; treat isolated build/test validation (ADR-006) as a separate corroborating dimension.
  - Reflection, framework wiring, or generated code referencing changed APIs. *Mitigation:* Document as known blind spots; never claim `100%` safety from static analysis alone.
  - Silently dropping failed analyzer runs or unresolved symbols. *Mitigation:* Enforce the `UNKNOWN` ≠ `LOW` rule and calibrate with UG-030 fixtures.

### 8. Implementation Handoff (UG-026, UG-027, UG-028)
This ADR defines the contract without implementing downstream tasks:
- **UG-026 (Impact Signatures & Persistence):** Reuse `ImpactSignatureGenerator` and `BuildContextReducer`, persist `impact_findings` via the next sequential Flyway migration (note: verify the highest applied migration version—currently `V7`—before creating `V8`), keep `FULL`/`PARTIAL`/`UNAVAILABLE` graph completeness intact, and add `UNKNOWN` to `ConfidenceLevel` without breaking existing `/api/v1` payloads.
- **UG-027 (Java API Compatibility — `ApiUsageAnalyzer`):** Integrate Revapi or japicmp behind a clear service boundary accepting baseline/candidate artifact JARs (or local test fixtures). Surface missing artifacts, classpath failures, timeouts, and tool errors as explicit diagnostics yielding `UNKNOWN` confidence. Do not run untrusted repository build plugins.
- **UG-028 (Source-Code Usage — `SourceCodeAnalyzer` & `ImpactMapper`):** Integrate JavaParser + Symbol Solver over consumer Java sources. Map resolved references to changed symbols from UG-027/UG-026; mark any symbol that cannot be resolved as `UNKNOWN` rather than unused. Keep execution deterministic and bounded (file count, size, timeout limits).

## Advantages and Disadvantages
- **Advantages:** Honest uncertainty reporting; clear separation between structural completeness, observed risk, and confidence; prevents dangerous false reassurance; provides a concrete contract for UG-026–UG-030.
- **Disadvantages:** Slightly more complex DTOs and UI badges (UG-029 must render both Risk and Confidence including `UNKNOWN` and `INSUFFICIENT_EVIDENCE`).

## Security Implications
- Static API and source analyzers must parse untrusted repository inputs with strict resource limits (timeouts, file/payload size caps, no XXE, no arbitrary code execution).
- Untrusted Maven build validation remains disabled (`upgradeguard.validation.enabled: false`) until ADR-006 isolation and threat tests pass.

## Implementation Impact
- **This PR (UG-025):** Documentation only (`ADR-009-impact-analysis-methodology.md`). No backend code, frontend code, API contracts, dependencies, or database migrations modified.
- **Follow-up PRs:** UG-026 (add `UNKNOWN` to `ConfidenceLevel`, persist `impact_findings`), UG-027 (`ApiUsageAnalyzer`), UG-028 (`SourceCodeAnalyzer`, `ImpactMapper`), UG-029 (UI badges for Risk + Confidence + `UNKNOWN`), UG-030 (calibration fixtures for false positives/negatives).
