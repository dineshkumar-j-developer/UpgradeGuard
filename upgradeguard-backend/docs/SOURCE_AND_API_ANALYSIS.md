# Source-Code and Structural API Compatibility Analysis

This document describes UpgradeGuard's source-code analysis and structural API compatibility pipeline introduced in `com.upgradeguard.impact.analyzer`.

## Scope & Honest Limitations

This implementation performs **structural bytecode API comparison** against AST-parsed Java source references. It does **not** perform full Java type-system resolution across external transitive JARs, behavioral/semantic compatibility detection, or binary ABI checking beyond class/constructor/method/field presence and hierarchy checks within the inspected artifact JARs.

## Architecture

1. **`SourceCodeAnalyzer`** (`src/main/java/com/upgradeguard/impact/analyzer/SourceCodeAnalyzer.java`)
   - Uses **JavaParser 3.26.3** (`LanguageLevel.JAVA_21`) — no regex-based Java parsing.
   - Discovers `.java` files under `src/main/java`, `src/test/java`, module POMs, and custom `<sourceDirectory>`/`<testSourceDirectory>` entries.
   - Extracts imports, wildcard/static imports, simple and fully qualified type references, annotations, constructor invocations (`new T(...)`), method invocations, and field accesses with relative source-file paths and line/column numbers.
   - Performs intra-file lexical type resolution (explicit imports, same-package declarations, field/parameter/local variable declarations). Unresolved references are explicitly marked `resolved = false`.
   - Syntax errors in individual files are recorded as diagnostics and do not abort analysis of other files.

2. **`JarApiMetadataExtractor`** (`src/main/java/com/upgradeguard/impact/analyzer/JarApiMetadataExtractor.java`)
   - Reads `.class` entries from Maven artifact JARs using a pure-JDK JVM classfile (JVMS §4) binary reader.
   - **Never** loads or initializes classes from analyzed JARs.
   - Extracts class FQCN, package, simple name, access flags, superclass, implemented interfaces, fields, methods, constructors (`<init>`), parameter counts, and deprecation flags.
   - Caches extracted structural metadata in-memory (`ConcurrentHashMap`) keyed by absolute path, file size, last-modified timestamp, and coordinates so unchanged JARs are never re-parsed and modified JARs invalidate cleanly.

3. **`MavenDependencyGraphResolver.resolveArtifact(...)`** (`src/main/java/com/upgradeguard/dependency/graph/MavenDependencyGraphResolver.java`)
   - Reuses the existing Eclipse Aether `RepositorySystem`, session creation, and credential-redaction helpers — no parallel resolver or duplicate repository config.
   - Checks the local Maven repository first and validates resolved JARs (non-empty and readable as a valid ZIP/JAR).
   - **Offline mode**: never attempts remote downloads; missing artifacts return `OFFLINE_MISSING`.
   - **Online mode**: downloads missing artifacts from configured remote repositories into `localRepositoryPath`, validates the resulting file, enforces exact coordinate/version matching (no version substitution), and caches locally for subsequent runs.
   - Classifies failures into `ArtifactResolutionFailureCategory` (`OFFLINE_MISSING`, `NOT_FOUND`, `NETWORK_UNAVAILABLE`, `REPOSITORY_UNAVAILABLE`, `AUTHENTICATION_FAILED`, `TIMEOUT`, `INVALID_ARTIFACT`, `CORRUPTED_JAR`, `UNSUPPORTED_FORMAT`, `VERSION_MISMATCH`, `UNKNOWN`) with sanitized error messages.
   - Only changed (`VERSION_CHANGED`) dependencies are resolved for API compatibility analysis.

4. **`ApiUsageAnalyzer`** (`src/main/java/com/upgradeguard/impact/analyzer/ApiUsageAnalyzer.java`)
   - Uses `MavenDependencyGraphResolver.resolveArtifact(...)` to obtain original and upgraded JARs before extracting metadata via `JarApiMetadataExtractor`.
   - Failed artifact downloads are **never** classified as `CONFIRMED_BREAKING_CHANGE`; they produce `INSUFFICIENT_EVIDENCE` findings with `UNKNOWN` confidence and structured diagnostics while analysis continues for all other dependencies.
   - Maps parsed source references to changed dependencies (`VERSION_CHANGED` entries from `GraphComparisonResponse`) using original JAR class ownership and unique package ownership.
   - Avoids false positives for imports/references owned by unrelated dependencies.
   - Checks:
     - **Class availability & relocation**: `CLASS_REMOVED` vs `CLASS_RELOCATED` (same simple name found in a different package in upgraded JAR).
     - **Method availability**: matches name and argument count, walking superclass and interface hierarchies present inside the JAR metadata.
     - **Constructor availability**: matches `<init>` accessibility and argument count.
     - **Field availability**: matches field name across the hierarchy inside the JAR metadata.
   - Produces deterministic SHA-256 `signatureHash` values and `api-<16-hex>` finding IDs.

4. **`ImpactMapper`** (`src/main/java/com/upgradeguard/impact/analyzer/ImpactMapper.java`)
   - Maps findings to V8 `impact_findings` dimensions:
     - `API_COMPATIBILITY` for class/member/metadata findings.
     - `SOURCE_USAGE` for `UNRESOLVED_REFERENCE` findings.
   - Enforces the invariant that `UNKNOWN` confidence is never mapped to `LOW` risk.

## Finding Classification & Confidence

| `CompatibilityStatus` | `ConfidenceLevel` | Risk Mapping (`ImpactMapper`) | Notes |
|---|---|---|---|
| `CONFIRMED_BREAKING_CHANGE` | `HIGH` | `CRITICAL` | Class removed/relocated, constructor removed, or method/field removed with complete in-JAR hierarchy. |
| `POTENTIAL_BREAKING_CHANGE` | `MEDIUM` | `HIGH` | Method/field missing in upgraded JAR, but hierarchy extends external type(s) not present in the JAR. |
| `COMPATIBLE` | `HIGH` | `LOW` | Referenced class/member found in both original and upgraded JAR metadata. |
| `UNRESOLVED` | `LOW` | `INSUFFICIENT_EVIDENCE` | Reference/wildcard import could not be resolved confidently or ownership is ambiguous across multiple changed deps. |
| `INSUFFICIENT_EVIDENCE` | `UNKNOWN` | `INSUFFICIENT_EVIDENCE` | Original or upgraded JAR metadata was unavailable. |

## Persistence Integration

`ImpactFindingPersistenceService.persistApiCompatibilityFindings(...)` reuses the existing `impact_findings` table (migration `V8__create_impact_findings.sql`), `ImpactFindingRepository`, and SHA-256 identity deduplication:
- Repeated runs update existing rows in place and preserve row IDs.
- Existing `GRAPH_CHANGE` findings are preserved and not pruned by API compatibility persistence.
- Tenant/owner checks reuse `requireOwnedSnapshot(...)`.

## Risk Assessment Integration

`UpgradeRiskAssessor.assess(comparison, signatures, validation, apiResult)` adds explainable, deterministic factors (keeping the 3-argument overload unchanged):
- `API_CONFIRMED_BREAKING_CHANGE`: weight `30`, cap `60`, minimum overall category `HIGH`.
- `API_POTENTIAL_BREAKING_CHANGE`: weight `12`, cap `24`.
- `UNRESOLVED`: `0` incompatibility points (recorded in `unverifiedAreas`).
- `INSUFFICIENT_EVIDENCE`: `0` incompatibility points (recorded in `unverifiedAreas`; downgrades `HIGH` confidence to `MEDIUM`).
- `COMPATIBLE`: recorded in `positiveEvidence`.

## Orchestration Integration

`AnalysisOrchestrationService` executes `SOURCE_AND_API_ANALYSIS` right after `IMPACT_SIGNATURES` whenever `SourceCodeAnalyzer`, `ApiUsageAnalyzer`, and `request.projectDirectory()` are available, passes the result to `UpgradeRiskAssessor`, and includes it in `AnalysisResponse.apiCompatibility` (optional field; backward compatible with older payloads).

## Known Limitations

- Method/constructor matching uses name and argument count rather than full static type-signature overload resolution (JavaParser symbol solver is not currently enabled).
- External superclasses/interfaces from transitive dependencies are not merged into the hierarchy search; missing members in such hierarchies are honestly downgraded to `POTENTIAL_BREAKING_CHANGE`.
- `JarApiMetadataExtractor` inspects default class roots and skips `META-INF/versions/*` multi-release overlays.
- Live source/API analysis requires `projectDirectory` on disk. Online artifact downloads require remote repository access and `offline = false`; otherwise UpgradeGuard uses cached JARs in `localRepositoryPath` only.
- PostgreSQL-backed `@Tag("integration")` tests and live Maven Central network tests are excluded from the default surefire suite.
