# UpgradeGuard — Testing Strategy

**Baseline:** `UG-DOC-05`, `UG-DOC-06`, `UG-PDF-01`

## 1. Test Pyramid & JUnit 5 Tag Taxonomy
| Tag / Layer | Scope | Execution Environment | CI Gate |
| :--- | :--- | :--- | :--- |
| **Untagged (Offline Unit)** | Parsers, profile evaluation, graph model, comparator, impact signatures, DTO validation, SSRF/URL allowlist rules | Surefire (`excludedGroups=integration,network,docker`) / Vitest | **Required on every PR** |
| **`@Tag("integration")` (PostgreSQL Integration)** | Flyway `V1`–`V10` migrations, `ddl-auto=validate`, JPA entity persistence, `SKIP LOCKED` job claiming & lease concurrency, auth/refresh rotation, cross-user IDOR tests | PostgreSQL 18 CI service (`DB_URL=jdbc:postgresql://localhost:5432/upgradeguard_test`) | **Required on every PR** |
| **API Contract Validation** | `docs/api/openapi.yaml` syntax, schema references, and response structures | `@redocly/cli lint docs/api/openapi.yaml` | **Required on every PR** |
| **`@Tag("network")`** | Live Maven Central POM fetching (`MavenCentralModelResolver`), live GitHub API calls | Explicit nightly/manual or online profile | Non-blocking in offline CI |
| **`@Tag("docker")`** | Isolated sandbox container execution, resource limits, network egress block | Docker-enabled runner (`UG-038`) | **Release gate for build validation** |
| **End-to-End Tests** | Full user journey (Auth -> Project -> Repo -> Analysis -> Graph -> Comparison -> Impact -> PDF) | Playwright (`UG-036`) | **Required for release candidate** |

## 2. Mandatory Integration Test Coverage (`@Tag("integration")`)
Every PR introducing persistence, security, or job orchestration must include PostgreSQL-backed integration tests covering:
1. **Flyway Migration & Schema Validation:** Clean migration from `V1` through latest `V*` with `spring.jpa.hibernate.ddl-auto=validate`.
2. **JPA Persistence:** Round-trip persistence of `users`, `refresh_tokens`, `github_grants`, `projects`, `repository_connections`, `analysis_jobs`, `analysis_runs`, `dependency_snapshots`, `dependency_nodes`, `dependency_edges`, and `reports`.
3. **Job Concurrency (`SKIP LOCKED`):** Two concurrent worker threads claiming from the same `QUEUED` pool never claim the same `analysis_jobs` row; expired leases recover cleanly.
4. **Authentication & Session Security:** Unauthenticated requests return `401`; refresh token rotation revokes the old token; presenting a revoked refresh token revokes the entire token family.
5. **Cross-User IDOR Prevention:** User A cannot read, update, delete, cancel, retry, or download User B's projects, repositories, jobs, analyses, or reports.

## 3. Baseline Verification Status
- **Offline Unit Tests (Verified):** `MavenEffectiveModelBuilderTest.shouldResolveDependencyVersionFromParentPom` and `shouldResolveDependencyVersionFromImportedBom` are tagged `@Tag("network")`, and `pom.xml` configures `<surefire.excludedGroups>integration,network,docker</surefire.excludedGroups>`. Executing `.\mvnw.cmd test -B "-DexcludedGroups=integration,network,docker" -o "-Daether.syncContext.named.factory=noop"` passed **71/71** tests (`0` failures, `0` errors, `0` skipped).
- **PostgreSQL Integration Tests (Configured in CI, Pending Implementation):** `backend-integration-test` in `.github/workflows/ci.yml` provisions `postgres:18` and runs `-Dgroups=integration`; test classes will be added during Week 2–6 (`UG-007`, `UG-008`, `UG-010`, `UG-016`, `UG-032`, `UG-033`).
- **Frontend Checks (Configured in CI, Not Run Locally):** `node_modules` is not installed in the workspace; `npm ci && npm run lint && npx tsc --noEmit && npm run build` will execute in CI and locally after `UG-011`.
