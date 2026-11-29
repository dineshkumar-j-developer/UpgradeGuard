# UpgradeGuard - Product Requirements Document

**Project:** UpgradeGuard  
**Scope:** Java + Maven MVP  
**Shared context and sources:** See `00_START_HERE.md` and `11_RESEARCH_REFERENCES.md`.

# Document 1 - Product Requirements Document (PRD)

## 1.1 Product summary

**Product name:** UpgradeGuard  
**Category:** Developer productivity / dependency upgrade impact analysis  
**Primary ecosystem:** Java + Maven  
**Delivery form:** Web application with GitHub repository connection and an analysis worker.

UpgradeGuard helps developers make a more informed decision about a dependency upgrade. Current dependency tools are valuable for finding outdated or vulnerable libraries and opening upgrade pull requests. Other tools compare public API surfaces or perform automated source migrations. UpgradeGuard's proposed value is to consolidate repository-specific impact evidence into one report.

## 1.2 Problem statement

A dependency upgrade may change the public API of the library, alter its transitive dependency graph, or change runtime behavior. A successful version-number update does not guarantee compatibility with the consuming application. A developer may need to inspect release notes, compare artifacts, trace source usages, inspect Maven's resolved graph, run tests and interpret build failures manually.

A peer-reviewed empirical study of Java/Maven projects analyzed 142,355 direct dependencies across 18,415 Maven artifacts. In that dataset, 71.60% of dependencies were not up to date. After automatic dependency updates, 11.58% of updates resulted in breaking changes affecting the client; almost half of those breaking changes arose during non-major updates. The study also identifies transitive dependencies as an important contributor. These findings establish that dependency-upgrade impact is a real research problem, but they do not prove that every project experiences the same rate. [R1]

## 1.3 Product vision

Make dependency-upgrade decisions more evidence-based by showing developers **what changed, where their project may be affected, and what validation actually ran**.

## 1.4 Target users and personas

### Persona A - Java application developer

- Maintains a Spring Boot or Java service.
- Receives dependency update pull requests from Dependabot/Renovate or creates upgrades manually.
- Wants a quick explanation of source files and methods that may be impacted.
- Values a concise report with references to evidence, not an unexplained risk score.

### Persona B - Java library maintainer

- Publishes or consumes Java libraries.
- Needs to understand whether a new upstream release remains compatible with the project's usage.
- Wants to see API changes and test/build outcomes before merging.

### Persona C - Reviewer / technical lead

- Reviews dependency-upgrade pull requests.
- Wants evidence to support approve, request changes, or investigate further.
- Needs clear distinction between confirmed compilation failures, likely source impacts, warnings and unknowns.

## 1.5 Jobs to be done

1. When I consider upgrading a Maven dependency, I want to see what changed between the installed and proposed versions.
2. When an API change may affect my code, I want to know which source locations use that API.
3. When a transitive dependency changes, I want to understand which parent dependency introduced it.
4. Before I merge an upgrade, I want to know whether a candidate build/test run completed and what it reported.
5. When analysis is incomplete, I want UpgradeGuard to say what it could not resolve instead of pretending the result is certain.

## 1.6 Product positioning

**Positioning statement:** For Java/Maven teams reviewing dependency upgrades, UpgradeGuard is an evidence-oriented upgrade impact analyzer that connects dependency and API changes to source-code usages and validation results. Unlike a tool whose primary workflow is opening update PRs, UpgradeGuard focuses on explaining the likely project-specific impact of one proposed upgrade. It is designed to complement dependency bots and established compatibility tools.

### What “better than existing solutions” means here

The MVP is not expected to outperform Dependabot, Renovate, Snyk, OpenRewrite, Revapi or Sonatype across their full feature sets. The project will test whether it can provide a more coherent **single-repository impact explanation** for a narrowly supported Java/Maven workflow.

The measurable comparison is against a baseline workflow assembled from existing tools:

- Renovate or Dependabot to identify/propose the version update;
- Maven dependency tooling to inspect the graph;
- Revapi or japicmp to compare public API changes;
- Java compiler/tests to validate the candidate; and
- manual inspection to map changes to project usages.

UpgradeGuard's value hypothesis is reducing the effort to connect those evidence sources and presenting the result with exact references. This hypothesis must be tested; it is not a proven market gap.

## 1.7 Competitor landscape and implications

| Product/tool | Established capability | Implication for UpgradeGuard |
|---|---|---|
| GitHub Dependabot | Opens security and version update pull requests; supports indirect dependency security updates in some ecosystems, with ecosystem-specific behavior. [R2] | Do not compete on update PR generation or vulnerability alerts. Accept a proposed upgrade as input. |
| Renovate | Supports Maven updates, versioning and configurable package rules; supports extensive update automation. [R3] | Do not recreate package update rules, schedules, grouping or automerge. Integrate conceptually with existing PR workflows. |
| Snyk Open Source | Scans dependencies and supports upgrade/fix PR workflows for Maven and other ecosystems; behavior differs between direct/transitive dependencies. [R4] | Do not claim that existing tools cannot recommend upgrades. Focus on source-usage evidence and explainability for one proposed update. |
| OpenRewrite | Provides recipes for source search/refactoring and migrations; recipes can combine code and build-file changes, including Java/framework migrations. [R5] | Do not claim source migration is a new capability. Use or link to recipes where appropriate; focus on impact reporting before remediation. |
| Revapi | Tracks Java API changes and can run as a Maven plugin or embedded library. [R6] | Reuse it as an API-diff engine rather than rebuilding API compatibility analysis. |
| japicmp | Established Java binary-compatibility comparison tool (evaluate as an alternative adapter in the prototype). | Benchmark it against Revapi; select based on machine-readable output and supported change types. |
| Maven Dependency Plugin | Resolves/lists dependencies, emits dependency trees and analyzes used/unused/undeclared dependencies. [R7] | Use it or Maven Resolver rather than inventing Maven dependency resolution. |
| Maven Enforcer | Can enforce dependency convergence and other build rules. [R8] | Treat convergence checks as a reusable signal, not a novel UpgradeGuard capability. |
| Sonatype Lifecycle / Dependency Management | Enterprise software composition analysis, policy and dependency risk management. | Enterprise dependency-risk products are an adjacent category; do not position UpgradeGuard as a full SCA replacement. Verify current packaging/pricing before any public comparison. |

### Competitive gap assessment

- **Already solved / mature:** update PRs, vulnerability alerts, version rules, Java API comparison, Maven dependency-tree output, dependency-convergence checks, source-code migration recipes.
- **Partially addressed by assembling tools:** mapping a reported API change to actual usages in a particular consumer project; explaining the full transitive path; tying that mapping to a controlled candidate build/test result; presenting these as a consistent evidence trail.
- **Potential differentiator to validate:** one report that traces `artifact change -> resolved dependency path -> impacted project usage -> candidate validation evidence`.
- **Not defensible as a claim:** “No tool does dependency upgrade analysis”, “AI detects all breaking changes”, “100% safe upgrades”, or “the first platform of its kind”.

## 1.8 MVP workflow

1. User signs in and connects a GitHub repository (initially GitHub only).
2. User chooses a repository and a commit/branch to analyze.
3. UpgradeGuard discovers the Maven project and its dependencies.
4. User selects one direct dependency and enters/selects a target version.
5. UpgradeGuard creates baseline and candidate dependency snapshots.
6. API compatibility adapter compares old and new artifacts.
7. Source analyzer tries to resolve affected API elements to source usages.
8. Optional validation runner executes the approved Maven validation command in an isolated environment.
9. Report summarizes confirmed blockers, likely impacts, graph changes, build/test status and unknowns.
10. User opens file/line evidence and can rerun analysis after changing the target version or source revision.

## 1.9 Functional scope and priority

### MUST - required for MVP

- GitHub repository connection or import of a public GitHub repository.
- Single-module Maven repository detection.
- Explicit repository revision/commit pinning.
- Dependency discovery and resolved dependency graph snapshot.
- User-selected artifact upgrade from current version to target version.
- Old/new public API comparison using Revapi or a validated alternative.
- Source-level usage matching for a documented subset of Java API changes.
- Transitive dependency path comparison for selected artifact and affected transitive artifacts.
- Evidence-backed report with file/line/signature, change type, confidence and analyzer limitations.
- Persistent job status/history and repeatable analysis inputs.
- Authentication, repository authorization and audit events.
- Unit/integration tests and reproducible fixture repositories.

### SHOULD - include if the core pipeline is stable

- Optional candidate compile/test run for user-authorized repositories.
- GitHub pull request reference support and a report link that can be pasted into a PR.
- Multi-module project detection with a clear unsupported/partial status.
- Markdown report export.
- User-selected Maven profiles and Java runtime version.
- Basic GitHub webhook for re-analysis when a selected PR changes.

### LATER - not in the first 8 weeks

- GitHub Check Run annotations and automatic PR comments.
- Automated source fixes or OpenRewrite recipe application.
- Build matrix across multiple JDK versions.
- Multi-module Maven reactor analysis and advanced profile resolution.
- Gradle and non-Java ecosystem support.
- Team organization, policy administration and enterprise SSO.
- Dedicated remote sandbox fleet and usage-based scaling.
- ML/LLM-based semantic risk prediction.

### OUT OF SCOPE

- Full software composition analysis (SCA) and vulnerability database replacement.
- Dependency update scheduling and automatic PR creation.
- General-purpose code review assistant.
- Guaranteed detection of behavioral/runtime incompatibilities.
- Automatic remediation of all breaking changes.
- Public execution service for arbitrary untrusted code during the student MVP.

## 1.10 Acceptance criteria for MVP

- A supported GitHub Maven repository can be imported and pinned to a commit SHA.
- Dependency discovery returns stable coordinates and paths for the documented fixture cases.
- A selected dependency can be analyzed from a baseline version to a target version.
- At least three controlled API-change fixtures (method removal, parameter/signature change, type removal/rename) are detected by the API-diff adapter.
- For supported statically resolvable usages, the report links to the correct source file and line.
- The report never labels an analysis “safe” solely because no finding was produced; it exposes coverage/unknown states.
- An analysis job can be restarted after process failure without creating duplicate completed reports for the same idempotency key.
- The same commit, dependency versions, profiles and tool versions produce materially consistent findings.
- Build validation status is one of `NOT_RUN`, `PASSED`, `FAILED`, `TIMED_OUT`, `UNAVAILABLE` or `PARTIAL` and is not inferred from API findings.

## 1.11 Product success metrics (targets, not measured results)

| Metric | MVP target | Measurement method |
|---|---:|---|
| Controlled fixture API-change detection | >= 90% of supported fixture change types | Golden test fixtures |
| Source usage localization precision | >= 85% on resolvable fixture usages | Compare findings with known file/line ground truth |
| Source usage localization recall | >= 75% on resolvable fixture usages | Compare expected usages with emitted findings |
| Dependency graph correctness | 100% on pinned fixture POMs | Compare against Maven's resolved dependency tree |
| Repeated-run reproducibility | Same classified findings on 10 repeated runs | Run same commit/versions/toolchain repeatedly |
| User-facing traceability | 100% of findings have evidence or explicit “unresolved” reason | Report schema validation |
| Analysis duration | Record P50/P95; target <= 5 min for small fixture projects | Instrument each pipeline stage; do not guarantee for arbitrary repos |

## 1.12 Key product risks

- Revapi/japicmp already cover API diff; the differentiator depends on reliable source mapping and report integration.
- Java source symbol resolution may fail for incomplete classpaths, generated sources, ambiguous dependencies or unusual compiler configurations.
- Runtime behavior changes may not be visible in public API metadata.
- Maven POM model/profile behavior is complex; partial support must be stated.
- Running repository build logic is a security-sensitive operation; Docker alone does not make hostile code safe.
- GitHub rate limits, private repository permissions and token expiry affect integration reliability.

---
