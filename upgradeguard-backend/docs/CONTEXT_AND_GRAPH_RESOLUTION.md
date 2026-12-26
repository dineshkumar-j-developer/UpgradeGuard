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

- **`MavenEffectiveModelBuilder.buildEffectiveModels(buildFiles, context)`** returns `EffectiveModelBundle` entries containing the full effective `Model`, raw `Model`, and diagnostics for each POM under the target context.
- **`MavenDependencyGraphResolver`** uses Apache Maven Resolver (`maven-resolver-provider:3.9.11`, `maven-resolver-supplier:1.9.24`) with:
  - Isolated session system/user properties from the target `MavenBuildContext`.
  - Configurable `MavenResolverConfiguration` (`offline(Path)` for deterministic local repositories, `mavenCentral(Path)` for Maven Central).
  - `ConflictResolver.CONFIG_PROP_VERBOSE = true` and `DependencyManagerUtils.CONFIG_PROP_VERBOSE = true` to preserve Maven's nearest-definition mediation, dependencyManagement overrides, and winning/overridden paths.
  - Strict descriptor verification (`SimpleArtifactDescriptorPolicy(false, false)`) on each collected node so missing/unreadable artifact descriptors are always recorded in `unresolvedArtifacts` and `diagnostics`, marking `complete = false`.
- **`ContextDependencyGraphService`** connects profile discovery, context generation, effective model building, and transitive graph resolution.
