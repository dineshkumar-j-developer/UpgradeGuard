# UpgradeGuard — 8-Week GitHub Issue Backlog (48 Tasks)

**Source Baseline:** `UG-PDF-01` through `UG-PDF-04` (Revised in Phase 2 Review)  
**Ownership Rule:** Every issue has **one** primary accountable owner (`M1` = Backend & Analysis, `M2` = Frontend & UX, `M3` = Infrastructure, Security & QA).  
**Schedule Adjustments Applied:**
- `V5` (`analysis_jobs`, `analysis_job_events`) schema creation is included in **Week 3 (`UG-016`)** so `V5 -> V6 -> V7` foreign keys are valid; `UG-032` (job lifecycle APIs) and `UG-033` (worker polling/leases/recovery) execute in Week 5–6.
- `UG-036` (Playwright E2E scaffolding and integration environment) is pulled forward into **Week 5** (scaffolding + auth/project/repo/graph smoke) with full workflow completion in Week 6 to decompress Week 6.

---

## Week 1 — Foundation & Contracts (`UG-001`–`UG-006`)

| ID | Title | Owner | Collaborators | Priority | Week | Dependencies |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UG-001` | Refresh repository and baseline audit | M3 | M1, M2 | P0 | W1 | Repo access |
| `UG-002` | Confirm MVP scope and architecture decisions | M1 | M2, M3 | P0 | W1 | UG-001 |
| `UG-003` | Establish Git and pull-request workflow | M3 | M1, M2 | P0 | W1 | UG-001 |
| `UG-004` | Create backend application skeleton and profiles | M1 | M3 | P0 | W1 | UG-001, UG-002 |
| `UG-005` | Define API and data contracts (`/api/v1` OpenAPI) | M1 | M2, M3 | P0 | W1 | UG-002 |
| `UG-006` | Set up database and migration baseline | M3 | M1 | P0 | W1 | UG-001, UG-002 |

### Week 1 Detailed Specifications
- **UG-001 (M3, P0, W1):** Inspect canonical repo, branches, docs, build/test baseline, and prototype assets. *Deliverable:* `docs/IMPLEMENTATION_GAP_REPORT.md`. *Acceptance:* Dated audit with verified pass/fail/not-run results; no unsupported claims. *Testing:* Run `mvnw test` and record exact counts.
- **UG-002 (M1, P0, W1):** Finalize Maven-first scope, modular monolith, API/worker roles, GitHub App OAuth, and ADRs (`ADR-001`–`ADR-008`). *Deliverable:* `docs/architecture/decisions/ADR-001`–`008`. *Acceptance:* Team signs off on all 8 ADRs; security boundaries explicit. *Testing:* Architecture consistency review.
- **UG-003 (M3, P0, W1):** Define branch naming, PR template, issue templates, and protected `main` rules. *Deliverable:* `.github/pull_request_template.md`, `ISSUE_TEMPLATE/`, `docs/GIT_WORKFLOW.md`. *Acceptance:* Sample PR template and branch rules documented. *Testing:* Verify templates render in GitHub.
- **UG-004 (M1, P0, W1):** Configure `api`/`worker` Spring profiles, `/actuator/health`, `@Tag("network")` on live Maven Central tests, and externalized secrets. *Deliverable:* Buildable backend skeleton + `.env.example`. *Acceptance:* Offline `mvnw test` passes without hiding real failures; health endpoint responds; no secrets hardcoded. *Testing:* Offline Surefire suite + Spring context startup test.
- **UG-005 (M1, P0, W1):** Publish `/api/v1` OpenAPI 3.0.3 contract and UUIDv4 JSON fixtures. *Deliverable:* `docs/api/openapi.yaml`, `README.md`, `examples/*.json`. *Acceptance:* M1 & M2 jointly approve all endpoints, UUIDv4 IDs, enums, and error codes; Redocly lint passes with 0 errors. *Testing:* `@redocly/cli lint docs/api/openapi.yaml`.
- **UG-006 (M3, P0, W1):** Verify PostgreSQL 18 + Flyway `V1`/`V2` baseline (`ddl-auto: validate`) and plan `V3`–`V10`. *Deliverable:* `docs/database/MIGRATION_PLAN.md`. *Acceptance:* Fresh DB migrates cleanly and passes JPA validation. *Testing:* Clean PostgreSQL startup + Flyway migrate test.

---

## Week 2 — Identity, Auth & GitHub (`UG-007`–`UG-012`)

| ID | Title | Owner | Collaborators | Priority | Week | Dependencies |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UG-007` | Implement user authentication | M1 | M3 | P0 | W2 | UG-004, UG-005, UG-006 |
| `UG-008` | Implement authorization and ownership checks | M1 | M3 | P0 | W2 | UG-007 |
| `UG-009` | Harden GitHub API client and token handling | M1 | M3 | P0 | W2 | UG-004, UG-005 |
| `UG-010` | Implement repository connection and project APIs | M1 | M2, M3 | P0 | W2 | UG-007, UG-008, UG-009 |
| `UG-011` | Build login, project and repository screens | M2 | M1 | P0 | W2 | UG-005, UG-007, UG-010 |
| `UG-012` | Create CI pipeline and test environment | M3 | M1, M2 | P0 | W2 | UG-003, UG-004, UG-006 |

### Week 2 Detailed Specifications
- **UG-007 (M1, P0, W2):** Implement `V3` (`users`, `refresh_tokens`), `SecurityConfig`, `JwtService`, `JwtAuthenticationFilter`, Argon2id/bcrypt hashing, `/api/v1/auth/{register,login,refresh,logout}`, `/users/me`, refresh rotation + reuse detection, CSRF origin validation on cookie endpoints, and auth rate limiting. *Testing:* Unit + PostgreSQL integration tests for auth, rotation, reuse revocation, and rate limits.
- **UG-008 (M1, P0, W2):** Enforce `owner_user_id == currentUser.id` on all project, repository, job, analysis, and report services (`V4`). *Testing:* Automated cross-user IDOR integration tests (`@Tag("integration")`) for every endpoint.
- **UG-009 (M1, P0, W2):** Implement GitHub App OAuth (`/github/authorize`, `/github/callback`), `github_grants` AES-256-GCM encryption (`V4`), conditional auth headers, SSRF URL validation, zip-slip guard, rate-limit handling, and token redaction in `GlobalExceptionHandler`. *Testing:* WireMock GitHub error, SSRF, and redaction unit tests.
- **UG-010 (M1, P0, W2):** Implement `/api/v1/projects` and `/api/v1/projects/{id}/repositories` with GitHub repo verification and `provider_repository_id` persistence (`V4`). *Testing:* PostgreSQL integration tests (`@Tag("integration")`).
- **UG-011 (M2, P0, W2):** Migrate React shell, in-memory access token + silent `/auth/refresh` client, login/register, GitHub OAuth connect, project CRUD, and repo connection pages. *Testing:* Vitest + RTL auth/form state tests.
- **UG-012 (M3, P0, W2):** Enable `.github/workflows/ci.yml` with offline Maven unit tests, PostgreSQL 18 integration tests, OpenAPI lint, frontend lint/typecheck/build, and Gitleaks secret scanning. *Testing:* Verify CI green on PR.

---

## Week 3 — Maven Discovery & Snapshots (`UG-013`–`UG-018`)

| ID | Title | Owner | Collaborators | Priority | Week | Dependencies |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UG-013` | Implement Maven file discovery | M1 | M3 | P0 | W3 | UG-009, UG-010 |
| `UG-014` | Implement effective POM/model processing | M1 | M3 | P0 | W3 | UG-013 |
| `UG-015` | Resolve transitive Maven dependencies | M1 | M3 | P0 | W3 | UG-014 |
| `UG-016` | Persist dependency snapshots and provenance (`V5`–`V7`) | M1 | M3 | P0 | W3 | UG-006, UG-015 |
| `UG-017` | Build analysis setup and progress UI | M2 | M1 | P1 | W3 | UG-005, UG-010 |
| `UG-018` | Create Maven dependency fixture suite | M3 | M1 | P0 | W3 | UG-013, UG-014 |

### Week 3 Detailed Specifications
- **UG-013 (M1, P0, W3):** Pin repo ref to immutable commit SHA; detect `pom.xml` files with bounded traversal; return `422` for non-Maven repos. *Testing:* Root, nested, multi-module, and no-POM fixtures.
- **UG-014 (M1, P0, W3):** Wire `MavenEffectiveModelBuilder` for parent POMs, properties, BOMs, and profiles; emit explicit diagnostics. *Testing:* Offline fixture tests for inheritance and profiles.
- **UG-015 (M1, P0, W3):** Wire `MavenDependencyGraphResolver` for direct/transitive coordinates, scopes, optionality, exclusions, and unresolved artifacts. *Testing:* Deterministic local-repo fixture graph tests.
- **UG-016 (M1, P0, W3):** Apply Flyway `V5` (`analysis_jobs`, `analysis_job_events`), `V6` (`analysis_runs`), and `V7` (`dependency_snapshots`, `dependency_nodes`, `dependency_edges`) in strict FK order; implement snapshot persistence with provenance. *Testing:* PostgreSQL Flyway + JPA persistence & restart tests (`@Tag("integration")`).
- **UG-017 (M2, P1, W3):** Build analysis setup form and `QUEUED`/`RUNNING`/`FAILED` stage polling UI. *Testing:* Vitest job state tests.
- **UG-018 (M3, P0, W3):** Create deterministic Maven test fixtures (parent POM, BOM, multi-module, profiles, exclusions, resolution failure). *Testing:* Executed in backend CI.

---

## Week 4 — Graph, Upgrades & Comparison (`UG-019`–`UG-024`)

| ID | Title | Owner | Collaborators | Priority | Week | Dependencies |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UG-019` | Design and implement dependency graph model | M1 | M2 | P0 | W4 | UG-015, UG-016 |
| `UG-020` | Implement graph API and retrieval | M1 | M2 | P0 | W4 | UG-005, UG-019 |
| `UG-021` | Implement upgrade candidate discovery | M1 | M2 | P0 | W4 | UG-015, UG-016 |
| `UG-022` | Implement graph visualization | M2 | M1 | P0 | W4 | UG-020 |
| `UG-023` | Implement upgrade comparison UI | M2 | M1 | P0 | W4 | UG-005, UG-021 |
| `UG-024` | Verify graph and comparison acceptance fixtures | M3 | M1 | P0 | W4 | UG-018, UG-019, UG-021 |

### Week 4 Detailed Specifications
- **UG-019 (M1, P0, W4):** Finalize deterministic node/edge model (`is_root`, `is_direct`, `resolution_status`, mediation paths) and migrate `MavenUpgradeApplier` + `DependencyGraphComparator`. *Testing:* Cycle, duplicate, and conflict unit tests.
- **UG-020 (M1, P0, W4):** Implement `GET /api/v1/analyses/{id}/dependencies` and `/diff` with pagination, size bounds, and ownership checks. *Testing:* Pagination, boundary, and IDOR integration tests.
- **UG-021 (M1, P0, W4):** Discover eligible upgrade versions from Maven metadata; persist `upgrade_candidates` (`V8`) with `metadata_source` and `rationale`. *Testing:* Metadata fixture & missing-metadata tests.
- **UG-022 (M2, P0, W4):** Migrate `DependencyGraphView` (React Flow + searchable table fallback, zoom/pan, node detail panel). *Testing:* Vitest component tests with large-graph cap.
- **UG-023 (M2, P0, W4):** Migrate `UpgradeAnalysisPage` & `ComparisonPage` backed by `/upgrade-candidates` and `/diff`. *Testing:* Vitest loading/no-change/error state tests.
- **UG-024 (M3, P0, W4):** Validate graph and diff outputs against `UG-018` fixtures; prepare integration environment for Week 5 Playwright scaffolding. *Testing:* CI regression fixture run.

---

## Week 5 — Impact Analysis, Risk & Early E2E Scaffolding (`UG-025`–`UG-030`, `UG-032`, `UG-036`)

| ID | Title | Owner | Collaborators | Priority | Week | Dependencies |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UG-025` | Define impact-analysis methodology and limits | M1 | M3 | P0 | W5 | UG-002, UG-019 |
| `UG-026` | Implement dependency change and impact signatures | M1 | M3 | P0 | W5 | UG-019, UG-025 |
| `UG-027` | Implement Java API compatibility analysis | M1 | M3 | P1 | W5 | UG-025 |
| `UG-028` | Implement source usage mapping | M1 | M3 | P1 | W5 | UG-025, UG-026 |
| `UG-029` | Build impact and risk results dashboard | M2 | M1 | P0 | W5 | UG-025–UG-028 |
| `UG-030` | QA impact-analysis fixture and calibration | M3 | M1 | P0 | W5 | UG-027, UG-028 |
| `UG-032` | Implement persistent analysis job lifecycle APIs | M1 | M3 | P0 | W5 | UG-016 |
| `UG-036` | Scaffold Playwright E2E and integration environment | M3 | M2, M1 | P0 | W5 | UG-011, UG-022, UG-023 |

### Week 5 Detailed Specifications
- **UG-025 (M1, P0, W5):** Document impact dimensions, confidence levels (`HIGH`,`MEDIUM`,`LOW`,`UNKNOWN`), and explicit limitations ADR. *Acceptance:* `UNKNOWN` never collapsed into `LOW` risk.
- **UG-026 (M1, P0, W5):** Migrate `ImpactSignatureGenerator` & `ContextReductionService`; persist `impact_findings` (`V8`). *Testing:* Reproducible SHA-256 signature tests.
- **UG-027 (M1, P1, W5):** Integrate Revapi/japicmp in `ApiUsageAnalyzer`; surface tool failures explicitly. *Testing:* Compatible vs. breaking fixture tests.
- **UG-028 (M1, P1, W5):** Integrate JavaParser + Symbol Solver in `SourceCodeAnalyzer`; mark unresolved symbols `UNKNOWN`. *Testing:* Consumer project usage fixture tests.
- **UG-029 (M2, P0, W5):** Migrate `ImpactSignaturesPage` & build risk dashboard with confidence badges and `UNKNOWN` states. *Testing:* Vitest UI state tests.
- **UG-030 (M3, P0, W5):** Calibrate impact fixtures for false positives/negatives and partial evidence. *Testing:* Impact QA regression suite.
- **UG-032 (M1, P0, W5):** Pulled forward to W5 (on `V5` schema from W3): implement `/repositories/{id}/analyses`, `/jobs/{id}`, `/events`, `/cancel`, `/retry`, idempotency keys, and state-machine guards. *Testing:* State transition, idempotency, and IDOR integration tests.
- **UG-036 (M3, P0, W5):** Pulled forward to W5: scaffold Playwright harness, deterministic test DB seed, and Auth -> Project -> Repo -> Graph E2E smoke (extended to PDF report in W6). *Testing:* Playwright smoke in CI.

---

## Week 6 — Worker Recovery, PDF Reports & Full Workflow (`UG-031`, `UG-033`–`UG-035`)

| ID | Title | Owner | Collaborators | Priority | Week | Dependencies |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UG-031` | Complete frontend workflow and visual consistency | M2 | M1 | P0 | W6 | UG-011, UG-017, UG-022, UG-023, UG-029 |
| `UG-033` | Implement worker processing and retry recovery | M1 | M3 | P0 | W6 | UG-032 |
| `UG-034` | Implement analysis history and report download UI | M2 | M1 | P1 | W6 | UG-031, UG-035 |
| `UG-035` | Generate PDF analysis reports | M1 | M2 | P1 | W6 | UG-016, UG-026–UG-028 |

### Week 6 Detailed Specifications
- **UG-031 (M2, P0, W6):** Connect all screens end-to-end with accessible navigation, responsive layout, and zero dead buttons. *Testing:* Component integration tests + full Playwright flow (`UG-036` extension).
- **UG-033 (M1, P0, W6):** Implement `worker` profile job poller (`SKIP LOCKED`), lease heartbeats, stale-lease reaper, exponential backoff retries, and cancellation checks. *Testing:* Concurrent worker & crash/recovery PostgreSQL integration tests (`@Tag("integration")`).
- **UG-034 (M2, P1, W6):** Build analysis history view and PDF report download UX (handling 404/expired/403). *Testing:* Vitest download & error handling tests.
- **UG-035 (M1, P1, W6):** Migrate `PdfReportService` (`V9` `reports`) reading strictly from persisted DB results; include commit SHA and limitations. *Testing:* PDFBox output assertions & missing-analysis 404 test.

---

## Week 7 — Containers, Security & Deployment (`UG-037`–`UG-042`)

| ID | Title | Owner | Collaborators | Priority | Week | Dependencies |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UG-037` | Containerize backend and worker roles | M3 | M1 | P0 | W7 | UG-004, UG-033 |
| `UG-038` | Build isolated validation worker prototype | M3 | M1 | P1 | W7 | UG-037, UG-041 |
| `UG-039` | Prepare deployment configuration | M3 | M1, M2 | P0 | W7 | UG-012, UG-037 |
| `UG-040` | Implement observability and operational safeguards | M3 | M1 | P1 | W7 | UG-032, UG-039 |
| `UG-041` | Perform security review and threat tests | M3 | M1, M2 | P0 | W7 | UG-008, UG-009, UG-037, UG-038 |
| `UG-042` | Run full integration and regression suite | M1 | M3 | P0 | W7 | UG-024, UG-030, UG-033, UG-035, UG-036 |

---

## Week 8 — Release Stabilization & Sign-Off (`UG-043`–`UG-048`)

| ID | Title | Owner | Collaborators | Priority | Week | Dependencies |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `UG-043` | Execute release acceptance test plan | M3 | M1, M2 | P0 | W8 | UG-039, UG-041, UG-042 |
| `UG-044` | Stabilize backend and fix release blockers | M1 | M3 | P0 | W8 | UG-042, UG-043 |
| `UG-045` | Stabilize frontend and accessibility | M2 | M3 | P0 | W8 | UG-031, UG-034, UG-043 |
| `UG-046` | Complete documentation and user guide | M3 | M1, M2 | P1 | W8 | UG-039, UG-041, UG-043 |
| `UG-047` | Prepare demo, handover and final sign-off | M3 | M1, M2 | P1 | W8 | UG-043, UG-046 |
| `UG-048` | Approve MVP release and next-phase backlog | M3 | M1, M2 | P0 | W8 | UG-043–UG-047 |
