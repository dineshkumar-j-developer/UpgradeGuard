# UpgradeGuard — Implementation Gap Report

**Date:** 2026-12-28  
**Canonical Repository:** `https://github.com/dineshkumar-j-developer/UpgradeGuard` (branch `main`, commit `05c560891fe90ee412f4f9a20bfc88f39a3bbbd7`)  
**Reference Prototype:** `https://github.com/dineshkumar-j-developer/upgradeguard-prototype` (branch `main`, commit `375ab2a`)  
**Baseline Documents Reviewed:**
- Implementation Readiness Pack (`UG-DOC-00` through `UG-DOC-06`)
- 8-Week Engineering Assignment Pack (`UG-PDF-01` through `UG-PDF-04`)
- Legacy Workspace Docs (`UpgradeGuard docs/ARCHITECTURE.md`, `DATABASE_DESIGN.md`, `DEVELOPMENT_ROADMAP.md`, `initial_schema.sql`, `PRD.md`, `SRS.md`)
- Backend Docs (`upgradeguard-backend/docs/MAVEN_BUILD_CONTEXT.md`, `CONTEXT_AND_GRAPH_RESOLUTION.md`)

---

## 1. Existing Implementation Assessment

### 1.1 Canonical Production Repository (`UpgradeGuard`)

| Area | Current State | Evidence / Notes |
| :--- | :--- | :--- |
| **Git & Branching** | Clean working tree on `main` (`05c5608`), ahead of the commit (`b98187e`) referenced in `UG-DOC-00`–`UG-DOC-06`. | `05c5608` added context-aware build context generation and Maven Resolver transitive graph resolution. |
| **Backend Stack** | Java 21, Spring Boot `4.2.0`, Spring Data JPA, PostgreSQL driver, Flyway, Jackson, Maven Model Builder `3.9.11`, Maven Resolver `1.9.24`. | `upgradeguard-backend/pom.xml` |
| **Project & Repo CRUD** | Implemented (`ProjectController`, `ProjectService`, `Project`, `RepositoryConnectionController`, `RepositoryConnectionService`, `RepositoryConnection`). | Backed by Flyway `V1__create_projects_table.sql` (`projects`) and `V2__create_repository_connections_table.sql` (`repository_connections`). |
| **GitHub Integration** | Implemented (`GitHubClient`, `GitHubService`, `GitHubController`, `GitHubExceptionHandler`). | Supports repository metadata, contents, trees, commits, and rate-limit exception mapping. |
| **Maven Discovery & Graph** | **Significantly advanced beyond `UG-DOC-01` snapshot:** `DependencyFileDetector`, `MavenPomParser`, `MavenProfileDiscovery`, `MavenProfileActivationEvaluator`, `MavenBuildContextGenerator`, `MavenEffectiveModelBuilder`, `MavenCentralModelResolver`, `MavenDependencyGraphResolver`, `ContextDependencyGraphService`. | `DependencyDiscoveryController` exposes `/api/dependencies/discover`, `/discover/contents`, `/parse`, and `/profiles`. Graph resolution is implemented in-service (`ContextDependencyGraphService`) with unit/integration tests, but not yet exposed via REST or persisted to PostgreSQL. |
| **Gradle Parser** | Basic `GradleDependencyParser` in `dependency/gradle/` (regex/text parsing); `dependency/parser/GradleDependencyParser.java` is an empty stub. | Per MVP scope (`UG-PDF-01`), Gradle support is **DEFERRED**. |
| **Security & Auth** | **Not implemented.** `SecurityConfig.java`, `JwtAuthenticationFilter.java`, `JwtService.java`, `CustomUserDetailsService.java` are empty placeholder files (32–46 bytes). | No Spring Security starter in `pom.xml`; all endpoints are unauthenticated. |
| **Impact & Source Analysis** | **Not implemented.** `ApiUsageAnalyzer.java`, `ImpactMapper.java`, `SourceCodeAnalyzer.java` are empty placeholder files (34–40 bytes). | No Revapi/japicmp or JavaParser dependencies in `pom.xml`. |
| **Jobs, Worker, Validation, PDF** | **Not implemented.** No job queue, worker role, upgrade comparison, impact signatures, isolated build validation, or PDF reporting exists in canonical. | `AsyncConfig.java`, `CorsConfig.java`, `JacksonConfig.java`, `ApiResponse.java`, `BadRequestException.java`, `ResourceNotFoundException.java` are also empty stubs. |
| **Frontend (`upgradeguard-frontend`)** | **Starter template only.** React `19.3.1`, TypeScript `~7.0.2`, Vite `^8.4.0`, `oxlint`. `src/App.tsx` is the default Vite counter screen. | `node_modules` is not installed in the workspace. |
| **Infrastructure & CI** | `upgradeguard-backend/Dockerfile` is empty (0 bytes). `compose.yml` defines `postgres:18` (port `5433`) and `pgadmin`. No `.github/workflows/` directory exists. | No `.env.example`, no health/actuator endpoint configured. |

---

## 2. Prototype Functionality Worth Migrating

Inspection of `upgradeguard-prototype` (`375ab2a`) identified tested, reusable components that should be **selectively migrated and adapted** to the production architecture (never wholesale-copied with in-memory `PrototypeAnalysisStore` assumptions):

### 2.1 Backend Components (High Reuse Value)

| Prototype Package / Class | Capability | Migration Guidance |
| :--- | :--- | :--- |
| `dependency/upgrade/` (`MavenUpgradeApplier`, `DependencyGraphComparator`, `UpgradeAnalysisService`, DTOs) | Applies proposed version overrides to POM/dependencyManagement, compares before/after graphs (`upgraded`, `added`, `removed`, `unchanged`, `RelationshipChange`). | Migrate domain logic and comparator; adapt outputs to persist into PostgreSQL (`upgrade_candidates`, `dependency_diffs`). |
| `dependency/signature/` (`ImpactSignatureGenerator`, `ImpactSignature`, `ImpactSignaturePayload`) | Deterministic SHA-256 impact signatures for changed dependency subgraphs across build contexts. | Migrate and align with `UG-026` and `UG-DOC-04` schema. |
| `dependency/reduction/` (`ContextReductionService`, `ContextGroup`, `ContextReductionResult`) | Coverage-preserving context grouping by identical impact signature. | Migrate for contextual grouping (`UG-026`). |
| `analysis/pdf/` (`PdfReportService`, `PdfChartRenderer`, `PdfDocumentLayout`, `PdfReportSource`, `PdfTheme`) | Apache PDFBox `3.0.4` report generation with charts, tables, and explicit limitations section. | Migrate and decouple from `PrototypeAnalysisStore`; generate strictly from persisted `analysis_runs`, `dependency_diffs`, `impact_findings`, and `validation_executions`. |
| `dependency/validation/` (`MavenValidationService`, `ProcessDockerCommandExecutor`, `ValidationPolicy`, `ValidationCancellationToken`) | Disposable Docker execution with `--security-opt=no-new-privileges`, `--cap-drop=ALL`, `--network=none` default, resource limits, and safe `NOT_PERFORMED` fallback. | Migrate **only** into the isolated worker role (`UG-038`), keeping build validation disabled by default until sandbox threat tests (`UG-041`) pass. |
| `github/client/GitHubClient` (zip-slip & sensitive-file filtering) & `GlobalExceptionHandler.sanitize()` | Bounded ZIP extraction (`maxEntries = 10_000`, path traversal guard, skips `.git`, `.env`, `.pem`, `.key`, `.p12`, `.jks`) and token/userinfo redaction. | Migrate into canonical `GitHubClient` and centralized exception handler immediately during hardening (`UG-009`). |
| `config/CorsConfig` | Allowlist CORS configuration that filters out `*` when `allowCredentials(true)` is set. | Adapt for canonical `CorsConfig.java`. |

### 2.2 Frontend Components (High Reuse Value)

The prototype `frontend/` (`React 19`, `TypeScript 5.8`, `Vite 6`, `React Router 7`, `TanStack Query 5`, `React Hook Form + Zod`, `Tailwind CSS v4`, `@xyflow/react` v12, `Vitest`, `Playwright`) provides a complete UI shell and visualization suite:
- **Layout & Navigation:** `AppShell`, `Sidebar`, `TopBar`, `ThemeContext`, `SessionContext`.
- **UI Primitives:** `Alert`, `Badge`, `Button`, `Card`, `Dialog`, `DiagnosticsList`, `ExpandableSection`, `Feedback`, `Field`, `Pagination`, `Tabs`, `Tooltip`, `StatusBadge`.
- **Graph Visualization:** `DependencyGraphView.tsx` + `graphLayout.ts` (React Flow layered layout, zoom/pan, change highlighting, searchable table fallback).
- **Workflow Pages:** `DashboardPage`, `ConnectRepositoryPage`, `DiscoveryPage`, `BuildContextsPage`, `DependencyGraphsPage`, `UpgradeAnalysisPage`, `ComparisonPage`, `ImpactSignaturesPage`, `ValidationPage`, `ReportPage`.
- **Migration Caveat:** Prototype frontend uses `/api/*` endpoints with `ApiResponse` (`{ success, data, message, diagnostics }`) and has **no login/auth/project-ownership screens**. It must be adapted to `UG-DOC-03` (`/api/v1/*`, `{ data, meta }`, `{ error }`), authentication flows (`UG-011`), and async job polling (`QUEUED` → `RUNNING` → terminal states).

---

## 3. Missing Functionality (Canonical vs. 16 Core Requirements)

| # | Core Product Requirement | Canonical Status | Gap Summary |
| :--- | :--- | :--- | :--- |
| 1 | User authentication & authorization | **Missing** | Empty security stubs; no `users` or `sessions`/`refresh_tokens` tables; no ownership/IDOR checks. |
| 2 | GitHub repository connection | **Partial** | `RepositoryConnection` exists without user ownership, `provider_repository_id`, `default_branch`, or grant/token lifecycle; `GitHubClient` has unsafe unconditional Bearer header. |
| 3 | Maven project & dependency discovery | **Implemented (Basic)** | Works for POM discovery/parsing/profiles; needs monorepo/depth bounds, commit SHA pinning, and persistence. |
| 4 | Effective Maven dependency resolution | **Implemented (Engine)** | `MavenEffectiveModelBuilder` exists; needs custom `<repositories>` handling/diagnostics and REST/worker wiring. |
| 5 | Transitive dependency graph generation | **Implemented (Engine)** | `MavenDependencyGraphResolver` & `ContextDependencyGraphService` exist; not exposed via API or persisted to DB. |
| 6 | Dependency upgrade candidate discovery | **Missing** | No service to query Maven metadata for eligible target versions with rationale. |
| 7 | Before-and-after dependency graph comparison | **Missing** | Present in prototype (`DependencyGraphComparator`, `MavenUpgradeApplier`); absent in canonical. |
| 8 | Impact signatures & contextual grouping | **Missing** | Present in prototype (`ImpactSignatureGenerator`, `ContextReductionService`); absent in canonical. |
| 9 | Java API compatibility analysis | **Missing** | `ApiUsageAnalyzer.java` is empty; no Revapi/japicmp integration. |
| 10 | Source-code dependency usage analysis | **Missing** | `SourceCodeAnalyzer.java` is empty; no JavaParser + Symbol Solver integration. |
| 11 | Explainable dependency upgrade risk assessment | **Missing** | `ImpactMapper.java` is empty; no risk scoring, confidence levels, or `UNKNOWN` distinction. |
| 12 | Persistent analysis jobs & history | **Missing** | No `analysis_jobs`, `analysis_job_events`, `analysis_runs`, or snapshot tables. |
| 13 | Background job processing | **Missing** | No worker profile, atomic job claiming (`SKIP LOCKED`), leases, heartbeats, retries, or cancellation. |
| 14 | Isolated build validation worker | **Missing** | Prototype has Docker validation service; canonical has neither worker role nor verified sandbox. Must remain disabled until `UG-038`/`UG-041` pass. |
| 15 | Downloadable analysis reports | **Missing** | Present in prototype (`PdfReportService`); absent in canonical. |
| 16 | Complete React frontend workflow | **Missing** | `upgradeguard-frontend` is a default Vite counter app. |

---

## 4. Architecture Discrepancies & Document Contradictions

1. **Legacy `UpgradeGuard docs/initial_schema.sql` vs. `UG-DOC-04` vs. Existing `V1`/`V2` Migrations:**
   - `initial_schema.sql` defines `app_user` (GitHub OAuth only), `github_installation`, `repository`, `repository_access`, `analysis_job`, `dependency_snapshot` (singular names).
   - `UG-DOC-04` defines `users`, `sessions`/`refresh_tokens`, `projects`, `repository_connections`, `analysis_jobs`, `analysis_runs`, etc. (plural names).
   - Existing `V1` and `V2` Flyway migrations already created `projects` and `repository_connections`.
   - **Resolution:** Follow `UG-DOC-04` and evolve forward from `V2` (`V3+`). Do **not** modify `V1`/`V2` or apply `initial_schema.sql`.
2. **Legacy `UpgradeGuard docs/DEVELOPMENT_ROADMAP.md` vs. `UG-PDF-01`:**
   - `DEVELOPMENT_ROADMAP.md` describes a solo college-pace plan (Week 1 = Revapi + JavaParser CLI proof).
   - `UG-PDF-01` defines the approved 3-member, 8-week MVP delivery plan (Week 1 = Foundation/Audit/Contracts/DB/CI).
   - **Resolution:** Follow `UG-PDF-01` and `UG-PDF-02`–`UG-PDF-04`.
3. **API Contract Mismatch (`UG-DOC-03` vs. Canonical Controllers vs. Prototype):**
   - Canonical controllers use `/api/projects`, `/api/dependencies/*` and Spring `ProblemDetail` errors.
   - Prototype uses `/api/*` and `{ success, message, data, diagnostics }`.
   - `UG-DOC-03` specifies `/api/v1/*`, `{ data, meta: { requestId } }`, and `{ error: { code, message, details, requestId } }`.
   - **Resolution:** Adopt `UG-DOC-03` (`/api/v1/*`) as the canonical v1 contract in `UG-005` before frontend migration.
4. **Outdated Backend Doc (`upgradeguard-backend/docs/MAVEN_BUILD_CONTEXT.md`):**
   - Claims transitive dependency graph resolution is "not yet implemented," contradicting commit `05c5608` (`MavenDependencyGraphResolver` + `CONTEXT_AND_GRAPH_RESOLUTION.md`).
5. **Frontend Version Drift:**
   - Canonical `upgradeguard-frontend` uses Vite `8.4.0` and TypeScript `~7.0.2`, while Prototype uses Vite `6.3.2` and TypeScript `~5.8.3`. Confirm compatible toolchain versions in `UG-001`/`UG-011`.
6. **Spring Boot `4.2.0` Dependency Compatibility:**
   - Canonical `pom.xml` uses `spring-boot-starter-parent:4.2.0` with `tools.jackson.databind.json.JsonMapper` (Jackson 3) alongside `com.fasterxml.jackson.core:jackson-databind`. Standardize Jackson usage and verify Spring Security / Actuator compatibility.

---

## 5. Security Gaps

| Severity | Finding | Location / Details |
| :--- | :--- | :--- |
| **CRITICAL** | **No Authentication or Authorization** | `SecurityConfig.java`, `JwtAuthenticationFilter.java`, `JwtService.java`, `CustomUserDetailsService.java` are empty. All API endpoints are publicly accessible with zero ownership/IDOR checks. |
| **HIGH** | **Unconditional `Authorization: Bearer` Header** | `GitHubClient.java` (lines 71–77) unconditionally sends `Authorization: Bearer ${github.token}` even if `githubToken` is blank/unset, and relies on a single global token rather than user/app-scoped grants. |
| **HIGH** | **No Worker/Sandbox Isolation** | `Dockerfile` is empty; no separate worker profile or disposable container boundary exists. Untrusted build execution must remain disabled until `UG-038` + `UG-041` pass. |
| **MEDIUM** | **No Centralized Error Sanitization / Secret Redaction** | Canonical `GlobalExceptionHandler.java` only handles `ProjectNotFoundException` and `MethodArgumentNotValidException`; it lacks the prototype's `sanitize()` redaction for tokens (`ghp_`, `github_pat_`, `Bearer `, URL userinfo) and generic 500 handling. |
| **MEDIUM** | **No SSRF / URL Allowlist Enforcement on Discovery** | Verify `GitHubService` enforces strict `https://github.com/<owner>/<repo>` validation across all endpoints and rejects loopback/private/link-local/metadata IPs. |
| **MEDIUM** | **No CORS Allowlist or Rate Limiting** | `CorsConfig.java` is empty; no rate limiting on auth or analysis submission endpoints. |

---

## 6. Test Baseline & Actual Results

### 6.1 Canonical Backend (`upgradeguard-backend`)

- **Command Executed:** `.\mvnw.cmd test -o -Daether.syncContext.named.factory=noop`
- **Result:** **73 tests run, 71 passed, 2 failed, 0 skipped** (Exit code `1`).
- **Passing Suites (10/11 classes, 71 tests):**
  - `DependencyDuplicateAnalyzerTest`: 1/1
  - `DependencyFileDetectorTest`: 1/1
  - `MavenBuildContextGeneratorTest`: 3/3
  - `MavenContextModelBuildingTest`: 9/9
  - `MavenPomParserTest`: 7/7
  - `MavenProfileActivationEvaluatorTest`: 18/18
  - `MavenProfileActivationParityTest`: 5/5
  - `MavenProfileDiscoveryTest`: 10/10
  - `GradleDependencyParserTest`: 6/6
  - `ContextDependencyGraphIntegrationTest`: 4/4
  - `MavenEffectiveModelBuilderTest`: 7/9 passed
- **Failing Tests (2):**
  1. `MavenEffectiveModelBuilderTest.shouldResolveDependencyVersionFromImportedBom` (expected `<2.18.2>` but was `<null>`)
  2. `MavenEffectiveModelBuilderTest.shouldResolveDependencyVersionFromParentPom` (expected `<3.4.0>` but was `<null>`)
  - **Root Cause:** Both tests perform live HTTP fetches against Maven Central (`MavenCentralModelResolver`) and fail in offline/sandboxed environments because canonical `pom.xml` does not tag/exclude `network` tests (unlike prototype `pom.xml` which sets `<surefire.excludedGroups>network,docker</surefire.excludedGroups>`).

### 6.2 Canonical Frontend (`upgradeguard-frontend`)

- **Command Executed:** Checked `node_modules` presence.
- **Result:** **NOT RUN** (`node_modules` is not installed; `App.tsx` is still the Vite starter template with no test runner configured).

---

## 7. Migration & Delivery Risks

1. **Network-Dependent Unit Tests Breaking CI:** Un-tagged Maven Central HTTP tests in `MavenEffectiveModelBuilderTest` will cause flaky or failing CI runs. Tag with `@Tag("network")` and use local/wiremock fixtures for unit tests.
2. **In-Memory Prototype State Leakage:** Prototype `PrototypeAnalysisStore` holds all analysis data in RAM. Migrating `AnalysisController` or frontend assumptions without adapting to PostgreSQL `analysis_jobs` / `analysis_runs` will break durability.
3. **API Contract Drift Between M1 and M2:** Prototype frontend expects `/api/*` and `ApiResponse`; canonical targets `/api/v1/*` (`UG-DOC-03`). Frontend migration must wait for `UG-005` OpenAPI sign-off.
4. **Java API Compatibility & Source Analysis Complexity (Week 5):** Revapi/japicmp and JavaParser Symbol Solver require resolved dependency JARs and classpaths. Unresolved symbols must explicitly report `UNKNOWN` rather than "no impact."
5. **Untrusted Build Execution:** Docker build validation must remain **disabled** until the isolated worker (`UG-038`) passes threat testing (`UG-041`).

---

## 8. Week-by-Week Implementation Sequence (Aligned to `UG-PDF-01`)

- **Week 1 — Foundation & Contracts (`UG-001`–`UG-006`):** Approve ADRs & Maven-first scope; standardize `pom.xml` (`network`/`docker` test tags, Spring Security/Actuator); publish `/api/v1` OpenAPI spec (`UG-005`); establish Git/PR workflow & CI skeleton; verify PostgreSQL + Flyway `V1`/`V2` baseline.
- **Week 2 — Identity, Auth & GitHub (`UG-007`–`UG-012`):** Implement `users` & `sessions`/`refresh_tokens` (`V3`), `SecurityConfig`, JWT/session auth, and project/repo ownership checks (IDOR tests); harden `GitHubClient` (conditional auth header, token redaction, zip-slip guard); build frontend login/project/repo screens (`UG-011`); enable full CI (`UG-012`).
- **Week 3 — Maven Discovery & Snapshots (`UG-013`–`UG-018`):** Pin analyses to immutable commit SHAs; wire `MavenEffectiveModelBuilder` & `MavenDependencyGraphResolver` to persist `dependency_snapshots`, `dependency_nodes`, and `dependency_edges`; create deterministic Maven fixture suite (`UG-018`); build analysis setup/progress UI (`UG-017`).
- **Week 4 — Graph API, Upgrades & Comparison (`UG-019`–`UG-024`):** Expose `/api/v1/analyses/{id}/dependencies` and `/diff`; migrate `MavenUpgradeApplier`, `DependencyGraphComparator`, and upgrade candidate discovery; migrate `DependencyGraphView` and `ComparisonPage` (`UG-022`, `UG-023`); verify with QA fixtures (`UG-024`).
- **Week 5 — Impact Analysis & Risk (`UG-025`–`UG-030`):** Define impact methodology/limits ADR (`UG-025`); migrate `ImpactSignatureGenerator` & `ContextReductionService` (`UG-026`); integrate Revapi/japicmp (`UG-027`) and JavaParser Symbol Solver (`UG-028`) with explicit `UNKNOWN` states; build impact/risk dashboard (`UG-029`) and QA calibration suite (`UG-030`).
- **Week 6 — Persistent Jobs, Worker & PDF Reports (`UG-031`–`UG-036`):** Implement `analysis_jobs` lifecycle, `SKIP LOCKED` worker claiming, leases, heartbeats, retries, and cancellation (`UG-032`, `UG-033`); migrate `PdfReportService` backed by persisted DB results (`UG-035`); complete integrated frontend workflow, history, and report download (`UG-031`, `UG-034`); add Playwright E2E suite (`UG-036`).
- **Week 7 — Containers, Security & Deployment (`UG-037`–`UG-042`):** Containerize API and worker roles (non-root, multi-stage `Dockerfile`); implement observability & rate limits (`UG-040`); perform security review & threat tests (`UG-041`); build/test isolated validation sandbox (`UG-038`, keep disabled if unverified); deploy and run full integration regression (`UG-039`, `UG-042`).
- **Week 8 — Release Stabilization & Sign-Off (`UG-043`–`UG-048`):** Execute release acceptance plan (`UG-043`); close P0 backend/frontend/a11y defects (`UG-044`, `UG-045`); finalize docs, demo pack, and release gate sign-off (`UG-046`–`UG-048`).

---

## 9. Recommended First GitHub Issues (Sprint 1 / Week 1)

Create these issues first (mapped to `UG-PDF-01` IDs) before writing feature code:

1. **`UG-002` (All, P0):** Confirm MVP scope, `/api/v1` API envelope, auth strategy (JWT vs. session), and core ADRs (superseding legacy `initial_schema.sql` and `DEVELOPMENT_ROADMAP.md`).
2. **`UG-003` (M3, P0):** Establish Git branch naming, PR template, branch protection on `main`, and CI check requirements.
3. **`UG-004` (M1, P0):** Standardize backend skeleton: tag network-dependent tests in `MavenEffectiveModelBuilderTest` (`@Tag("network")`), configure `surefire.excludedGroups`, add `/actuator/health`, and update `MAVEN_BUILD_CONTEXT.md`.
4. **`UG-005` (M1 + M2, P0):** Publish OpenAPI 3.x `/api/v1` contract specification and JSON fixtures for Auth, Projects, Repositories, Jobs, Graph, Diff, Impact, Validation, and Reports.
5. **`UG-006` (M3 + M1, P0):** Verify local PostgreSQL + Flyway `V1`/`V2` migration baseline, add `.env.example`, and define `V3+` migration conventions aligned with `UG-DOC-04`.
6. **`UG-012` (M3, P0):** Set up GitHub Actions CI workflow (Maven unit tests excluding `network,docker`, frontend lint/typecheck/build, secret scanning).
