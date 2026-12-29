# UpgradeGuard — Phase 2 Final Review & Sign-Off

**Date:** 2026-12-28 (Final Corrections Applied)  
**Status:** Foundation Ready for Team Sign-Off (`M1`, `M2`, `M3`)

---

## 1. Corrections Made

1. **Separated GitHub App Installation from User Authorization (`ADR-008`, `MIGRATION_PLAN.md`, `openapi.yaml`):**
   - Separated App installation (`github_installations`) from user-to-server OAuth (`user_github_grants`, `github_oauth_states`).
   - Documented App JWT creation (RS256, `iss = GITHUB_APP_ID`, max 10 min) and per-repository scoped installation token minting (`POST /app/installations/{installation_id}/access_tokens` with `repositories` + `permissions: { contents: "read", metadata: "read" }`).
   - Defined AES-256-GCM token encryption, 8h user token refresh, `REVOKED` status handling, and pre-analysis access revalidation.
2. **Maven Network-Dependent Tests Tagged & Verified (`MavenEffectiveModelBuilderTest.java`, `pom.xml`):**
   - Tagged `shouldResolveDependencyVersionFromParentPom` and `shouldResolveDependencyVersionFromImportedBom` with `@Tag("network")`.
   - Configured `<surefire.excludedGroups>integration,network,docker</surefire.excludedGroups>` in `upgradeguard-backend/pom.xml`.
   - Executed offline CI unit-test command: **71/71 passed, 0 failures, 0 errors, 0 skipped**.
3. **Resolved All 51 OpenAPI Warnings (`docs/api/openapi.yaml`):**
   - Added `info.license`, updated `servers[0].url` to `https://api.upgradeguard.dev/api/v1`, added `description` to all 9 tags, added `operationId` and `4xx` responses to every endpoint, and added `GET /github/installations`.
   - Re-ran `@redocly/cli lint docs/api/openapi.yaml`: **0 errors, 0 warnings** (`131ms`).
4. **Database Migration Ordering (`V5 -> V6 -> V7`):**
   - `V5` (`analysis_jobs`, `analysis_job_events`) schema creation is scheduled in Week 3 (`UG-016`) before `V6` (`analysis_runs`) and `V7` (`dependency_snapshots`, `dependency_nodes`, `dependency_edges`).
5. **Authentication Security (`ADR-001`) & CI Verification (`.github/workflows/ci.yml`, `TESTING_STRATEGY.md`):**
   - Clearly distinguished executed checks (`backend-unit-test`, `openapi-lint`) from CI-configured checks awaiting Week 2+ feature/test implementation (`backend-integration-test`, `frontend-check`, `secret-scan`).

---

## 2. Architecture Decisions Still Requiring Approval

| ADR | Decision Summary | Status | Approvers |
| :--- | :--- | :--- | :--- |
| [ADR-001](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-001-auth-and-authorization.md) | In-memory 15m JWT + rotating `HttpOnly` refresh cookie + reuse detection + service-boundary ownership | **Pending** | M1, M2, M3 |
| [ADR-002](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-002-api-versioning-and-response-standards.md) | `/api/v1` `{ data, meta }` / `{ error }` envelopes + UUIDv4 IDs | **Pending** | M1, M2 |
| [ADR-005](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-005-dependency-graph-persistence.md) | Normalized relational graph tables (`V6`–`V8`) with explicit root node | **Pending** | M1, M2 |
| [ADR-006](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-006-secure-docker-worker-isolation.md) | Disposable hardened Docker sandbox, disabled by default until `UG-038`/`UG-041` pass | **Pending** | M3, M1 |
| [ADR-008](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-008-github-authorization.md) | GitHub App (separated installation + user OAuth + scoped 1h tokens + AES-256-GCM grants) | **Pending** | M1, M3 |

---

## 3. Database Migration Dependency Diagram

```mermaid
flowchart TD
    V1["V1: projects (existing)"] --> V2["V2: repository_connections (existing)"]
    V2 --> V3["V3: users, refresh_tokens (W2)"]
    V3 --> V4["V4: projects.owner_user_id, github_installations, user_github_grants, github_oauth_states (W2)"]
    V4 --> V5["V5: analysis_jobs, analysis_job_events (W3 Schema / W5-W6 Logic)"]
    V5 --> V6["V6: analysis_runs (W3)"]
    V6 --> V7["V7: dependency_snapshots, dependency_nodes, dependency_edges (W3)"]
    V7 --> V8["V8: upgrade_candidates, dependency_diffs, impact_findings (W4-W5)"]
    V6 --> V9["V9: validation_executions, reports (W6-W7)"]
    V3 --> V10["V10: audit_events (W7)"]
```

---

## 4. GitHub Authorization Sequence (`ADR-008`)

```mermaid
sequenceDiagram
    participant U as User (React UI)
    participant API as Spring Boot API
    participant DB as PostgreSQL
    participant GH as GitHub App / OAuth

    U->>GH: 1. Install UpgradeGuard GitHub App & select repos
    GH-->>U: Redirect with installation_id
    U->>API: 2. GET /api/v1/github/authorize (Bearer JWT)
    API->>DB: Store single-use state_hash (10m TTL)
    API-->>U: Return GitHub OAuth URL + state
    U->>GH: 3. Approve user-to-server OAuth
    GH-->>API: 4. GET /api/v1/github/callback?code=...&state=...&installation_id=...
    API->>DB: Verify & consume state_hash for user_id
    API->>GH: Exchange code for user OAuth token (ghu_/ghr_)
    API->>GH: GET /user/installations (verify user owns installation)
    API->>DB: Upsert github_installations & AES-256-GCM user_github_grants
    Note over API,GH: 5. On repo connect / analysis: mint RS256 App JWT (10m)<br/>POST /app/installations/{id}/access_tokens<br/>scoped to {repositories: [repo], permissions: {contents: read, metadata: read}}
```

---

## 5. Authentication Security Design (`ADR-001`)

- **Access Token:** 15-minute (`900s`) JWT stored **only in React memory**; sent via `Authorization: Bearer <token>`.
- **Refresh Token:** 7-day opaque 256-bit secret, stored as SHA-256 hash in `refresh_tokens` (`V3`), delivered in `ug_refresh` cookie (`HttpOnly; SameSite=Lax; Path=/api/v1/auth`; `Secure=true` in prod, `Secure=false` in local HTTP dev).
- **Rotation & Reuse Detection:** `/auth/refresh` rotates the token and records `replaced_by_token_id`. Presenting a revoked token revokes the entire `token_family_id` and logs an `audit_events` alert.
- **CSRF & Rate Limiting:** `/auth/refresh` and `/auth/logout` validate `SameSite=Lax` + `Origin`/`Referer` against `CORS_ALLOWED_ORIGINS`. `/auth/login` and `/auth/register` enforce rate limits (`429 Too Many Requests`).

---

## 6. OpenAPI Validation Results

- **Command Executed:** `npx --yes @redocly/cli lint docs/api/openapi.yaml`
- **Result:** **PASSED (Exit Code `0`, `131ms`)** — `0` errors, `0` warnings.

---

## 7. CI and Integration-Test Verification Status

| CI Job / Check | Command | Execution Status |
| :--- | :--- | :--- |
| `backend-unit-test` | `.\mvnw.cmd test -B "-DexcludedGroups=integration,network,docker" -o "-Daether.syncContext.named.factory=noop"` | **EXECUTED & PASSED** (71 run, 0 failed, 0 skipped; 2 live Maven Central tests excluded via `@Tag("network")`) |
| `openapi-lint` | `npx --yes @redocly/cli lint docs/api/openapi.yaml` | **EXECUTED & PASSED** (0 errors, 0 warnings) |
| `backend-integration-test` | `./mvnw test -B -Dgroups=integration -Dspring.profiles.active=test` (against `postgres:18` service) | **CONFIGURED IN CI — NOT YET EXECUTED** (integration tests for Flyway, JPA, `SKIP LOCKED`, auth rotation, IDOR to be added in `UG-007`–`UG-033`) |
| `frontend-check` | `npm ci && npm run lint && npx tsc --noEmit && npm run build` | **CONFIGURED IN CI — NOT YET EXECUTED** (`node_modules` not installed in local workspace; starter Vite app pending `UG-011`) |
| `secret-scan` | `gitleaks/gitleaks-action@v2` | **CONFIGURED IN CI — NOT YET EXECUTED** (runs on GitHub Actions PR/push) |

---

## 8. Updated Eight-Week Dependency Schedule

- **W1 (`UG-001`–`006`):** Audit, ADRs, Git workflow, backend `api`/`worker` skeleton + `@Tag("network")` fix, `/api/v1` OpenAPI, PostgreSQL/Flyway baseline.
- **W2 (`UG-007`–`012`):** Auth (`V3`), ownership/IDOR (`V4`), GitHub App OAuth + `GitHubClient` hardening, project/repo APIs, login/project/repo UI, CI pipeline.
- **W3 (`UG-013`–`018`):** Maven discovery, effective POM, transitive graph resolver, `V5`–`V7` migrations & snapshot persistence (`UG-016`), analysis setup UI, Maven fixtures.
- **W4 (`UG-019`–`024`):** Graph model/comparator, `/dependencies` & `/diff` APIs, upgrade candidates, React Flow graph & comparison UI, QA fixture verification.
- **W5 (`UG-025`–`030`, `UG-032`, `UG-036`):** Impact methodology, signatures/groups, Revapi/JavaParser analyzers, impact dashboard, QA calibration, **job lifecycle APIs (`UG-032`)**, **Playwright E2E scaffolding (`UG-036`)**.
- **W6 (`UG-031`, `UG-033`–`035`):** Integrated frontend workflow, `SKIP LOCKED` worker & retry recovery, PDF reports, history/download UI, full Playwright E2E completion.
- **W7 (`UG-037`–`042`):** Containerization, isolated validation sandbox (disabled unless `UG-041` passes), deployment, observability, security threat tests, full regression.
- **W8 (`UG-043`–`048`):** Release acceptance, backend/frontend stabilization, docs, demo handover, release gate sign-off.

---

## 9. Remaining Technical Risks

1. **Offline Parent/BOM Fixture Coverage:** The 2 `@Tag("network")` tests in `MavenEffectiveModelBuilderTest` require network access; offline deterministic parent/BOM fixtures should be added in `UG-014`/`UG-018`.
2. **GitHub App Credentials for Dev/Staging:** `UG-009` requires registering a dev GitHub App (and WireMock stubs for CI) before live private-repo testing.
3. **Docker Sandbox Availability (`ADR-006`):** Free-tier PaaS hosts may not support nested Docker; build validation remains disabled (`NOT_PERFORMED`) unless `UG-038` + `UG-041` pass.

---

## 10. Final Sign-Off Checklist

| Decision / Gate | Evidence | Responsible Reviewer | Status |
| :--- | :--- | :--- | :--- |
| **Offline Maven Unit Test Baseline** | `.\mvnw.cmd test -B "-DexcludedGroups=integration,network,docker" -o "-Daether.syncContext.named.factory=noop"` -> 71/71 passed | M1, M3 | **Passed** |
| **OpenAPI 3.0.3 Contract Validation** | `npx --yes @redocly/cli lint docs/api/openapi.yaml` -> 0 errors, 0 warnings (`131ms`) | M1, M2 | **Passed** |
| **ADR-001: Auth & Session Security** | [ADR-001](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-001-auth-and-authorization.md) | M1, M2, M3 | **Pending** |
| **ADR-002: `/api/v1` Envelopes & UUIDv4** | [ADR-002](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-002-api-versioning-and-response-standards.md) | M1, M2 | **Pending** |
| **ADR-003 & ADR-004: PG Queue & Worker Split** | [ADR-003](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-003-postgresql-job-queue.md), [ADR-004](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-004-api-and-worker-architecture.md) | M1, M3 | **Pending** |
| **ADR-005: Graph Persistence Model** | [ADR-005](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-005-dependency-graph-persistence.md) | M1, M2 | **Pending** |
| **ADR-006: Isolated Docker Validation Gate** | [ADR-006](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-006-secure-docker-worker-isolation.md) (disabled by default) | M3, M1 | **Blocked** (until `UG-038`/`UG-041` pass) |
| **ADR-007: Maven-First MVP Scope** | [ADR-007](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-007-maven-first-mvp-scope.md) | M1, M2, M3 | **Pending** |
| **ADR-008: GitHub App Separation & Encryption** | [ADR-008](file:///c:/Users/Admin/OneDrive/Documents/UpgradeGuard-1/docs/architecture/decisions/ADR-008-github-authorization.md) | M1, M3 | **Pending** |
| **PostgreSQL Integration & Frontend CI Runs** | `.github/workflows/ci.yml` configured; awaiting W2 feature/test PRs | M3, M1, M2 | **Pending** |
