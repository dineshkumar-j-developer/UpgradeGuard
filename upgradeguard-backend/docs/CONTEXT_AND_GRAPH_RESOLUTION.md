# Supported Build-Context Generation and Transitive Dependency Resolution

## Phase 2A — Supported Build-Context Generation

- **`MavenBuildContextGenerator`** (`com.upgradeguard.dependency.discovery.MavenBuildContextGenerator`) generates candidate `MavenBuildContext` instances from discovered `MavenProfileDefinition`s:
  - Always includes a clean baseline context (default JDK `21`, no host properties leaked).
  - Synthesizes candidates across JDK versions/ranges, OS families/properties, user properties (`-Dkey=value`), explicit-only profiles, and `activeByDefault` deactivation.
  - Evaluates each candidate with `MavenProfileActivationEvaluator` and deduplicates equivalent contexts.
  - Enforces an explicit `maxContexts` limit (default `32`), recording a `WARNING` diagnostic and setting `truncated = true` when reached.
  - Reports unsupported or unevaluable conditions (e.g., file activation without `projectDirectory`, regex OS version patterns, unresolved placeholders) as `WARNING` diagnostics.
- Output types: `GeneratedBuildContext` and `BuildContextGenerationResult`.

## Phase 2B — Context-Specific Transitive Dependency Graphs

- **`MavenEffectiveModelBuilder.buildEffectiveModels(buildFiles, context, localRepositoryPath)`** returns `EffectiveModelBundle` entries containing the full effective `Model`, raw `Model`, and diagnostics for each POM under the target context. When `localRepositoryPath` is supplied (offline mode in `ContextDependencyGraphService`), parent POMs and imported BOMs are resolved strictly through `LocalRepositoryModelResolver` with no network calls.
- **`MavenDependencyGraphResolver`** uses Apache Maven Resolver (`maven-resolver-provider:3.9.11`, `maven-resolver-supplier:1.9.24`) with:
  - Isolated session system/user properties from the target `MavenBuildContext`.
  - Configurable `MavenResolverConfiguration` (`offline(Path)` for deterministic local repositories, `mavenCentral(Path)` for Maven Central).
  - `ConflictResolver.CONFIG_PROP_VERBOSE = true` and `DependencyManagerUtils.CONFIG_PROP_VERBOSE = true` to preserve Maven's nearest-definition mediation, first-declaration behavior, dependencyManagement overrides, and winning/overridden paths.
  - Strict descriptor verification (`SimpleArtifactDescriptorPolicy(false, false)`) on each collected node so missing/unreadable artifact descriptors are always recorded in `unresolvedArtifacts` and `diagnostics`, marking `complete = false`.
  - Credential redaction (`https://***:***@...`) in diagnostic and unresolved artifact error messages.
- **`ContextDependencyGraphService`** connects profile discovery, context generation, effective model building (using `LocalRepositoryModelResolver` when `offline` is enabled), and per-module transitive graph resolution without merging modules together.

## Downstream Data Contracts (Part 1 → Part 2)

| Record | Purpose | Potentially Unavailable / Nullable Fields |
|---|---|---|
| `GeneratedBuildContext` | Canonical build context (`contextId`, `context`, `activeProfileIds`, `inactiveProfileIds`, `rationale`) | `contextId` is assigned only after deduplication; `context.projectDirectory` may be `null` |
| `BuildContextGenerationResult` | Generated contexts, diagnostics, `maxContextsLimit`, `truncated` | `diagnostics` is empty when no warnings occurred |
| `EffectiveModelBundle` | Per-module `sourceFile`, `effectiveModel`, `rawModel`, `diagnostics` | `effectiveModel` / `rawModel` are `null` when XML parsing or model building fails completely |
| `ArtifactCoordinate` | Canonical Maven coordinate (`groupId`, `artifactId`, `extension`, `classifier`, `version`, `versionlessKey()`, `coordinates()`) | `classifier` defaults to `""`; `extension` defaults to `"jar"`; `version` may be `""` if unresolvable |
| `DependencyGraphNode` | Resolved graph node (`id`, `coordinate`, `scope`, `optional`, `depth`, `resolved`, `paths`, `managedByVersion`) | `depth == 1` indicates direct, `depth > 1` indicates transitive; `managedByVersion` is only set when Aether records `NODE_DATA_PREMANAGED_VERSION` |
| `DependencyGraphEdge` | Dependency edge (`from`, `to`, `scope`, `optional`, `exclusions`, `declaredVersion`, `mediated`) | `exclusions` is empty when none declared; `declaredVersion` reflects pre-managed version when available |
| `VersionConflict` | Mediation decision (`versionlessKey`, `selectedVersion`, `overriddenVersion`, `reason`, `winningPath`, `overriddenPath`) | `reason` is `NEAREST_DEFINITION`, `FIRST_DECLARATION`, or `DEPENDENCY_MANAGEMENT`; not every conflict implies incompatibility |
| `UnresolvedArtifact` | Missing or unreadable artifact (`coordinates`, `requestedBy`, `reason`) | `coordinates` uses `:?` suffix when version is missing after model resolution |
| `ModuleDependencyGraph` | Separate graph per Maven module with `complete` flag | `complete` is `false` if any artifact is unresolved or any `ERROR` diagnostic exists |
| `ContextDependencyGraph` | All `ModuleDependencyGraph`s and diagnostics for one `GeneratedBuildContext` | `complete` is `true` only when every module graph is complete |

## Managed Dependency Provenance

`MavenEffectiveModelBuilder` determines `managementSource` using Maven's `InputLocation` tracking:
- `LOCAL`: Defined in the current POM's `<dependencyManagement>`.
- `PARENT_POM`: Defined in an ancestor POM in `ModelBuildingResult.getModelIds()`.
- `IMPORTED_BOM`: Defined in a directly imported BOM (including BOMs declared in active profiles or with interpolated property versions).
- `UNKNOWN`: Provenance could not be reliably established (e.g., transitive BOM-of-BOM or missing `InputLocation`). Provenance is never fabricated.

## UG-019 — Deterministic Dependency Graph Model & Validation

- **Stable Node Identifiers:** Each `DependencyGraphNode` uses its normalized Maven coordinate (`ArtifactCoordinate.coordinates()` — `groupId:artifactId:extension[:classifier]:version`) as its stable ID, with `stableId()` falling back to the coordinate string if `id` is blank.
- **Direct vs. Transitive Semantics:** `DependencyGraphNode.isDirect()` (`depth == 1`) and `isTransitive()` (`depth > 1`) explicitly distinguish direct from transitive dependencies. Blank scopes normalize to `"compile"`.
- **Canonical Deterministic Ordering:**
  - `DependencyGraphNode.paths` are deduplicated and lexicographically sorted.
  - `DependencyGraphEdge.exclusions` are filtered, deduplicated, and sorted.
  - `ModuleDependencyGraph` canonically sorts `nodes` (by depth, stableId, scope), `edges` (by from, to, scope), `versionConflicts`, `unresolvedArtifacts`, and `diagnostics`.
  - `ContextDependencyGraph` canonically sorts `moduleGraphs` (by `sourceFile`, `moduleCoordinates`) and `diagnostics`.
- **Structural Validation (`DependencyGraphValidator`):** Validates non-blank node IDs, present coordinates, non-negative depths, no duplicate node IDs, no missing edge references (permitting `moduleCoordinates` as the implicit root source), no self-loop edges, no duplicate edges, and no duplicate module graphs within a `ContextDependencyGraph`.
