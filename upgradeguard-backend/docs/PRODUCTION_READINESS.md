# Production Readiness Assessment

> **Status:** **READY FOR STAGING / PRE-PRODUCTION** — not yet cleared for untrusted multi-tenant production Docker execution until the `HIGH` deployment controls below are verified in the target environment. See [SECURITY_REMEDIATION_MILESTONE_2A.md](SECURITY_REMEDIATION_MILESTONE_2A.md) for the Milestone 2A security fixes, credential rotation requirements, and Git history cleanup recommendation.

## Verified Passing (Real Execution — Phase 8)

| Test Category | Command | Executed | Passed | Failed | Errors | Skipped |
|---|---|---:|---:|---:|---:|---:|
| Default unit & controller suite | `.\mvnw.cmd test` | 236 | 236 | 0 | 0 | 0 |
| PostgreSQL 18.7 integration suite (`V1`–`V10` Flyway + JPA `validate` + 4-worker `PESSIMISTIC_WRITE` concurrency + stale-job recovery) | Ephemeral `postgres:18` + `.\mvnw.cmd test "-Dgroups=integration" "-Dsurefire.excludedGroups=network,docker"` | 8 | 8 | 0 | 0 | 0 |
| Live Docker 29.5.3 container isolation probe (`--user 65534:65534`, `--cap-drop=ALL`, `--security-opt=no-new-privileges`, `--read-only`, `--tmpfs`, `--ipc=none`, `--memory`/`--memory-swap`, `--cpus`, `--pids-limit`, `--network=none`) | `docker run --rm ...` | 1 | 1 | 0 | 0 | 0 |

### Improvements Completed in Phase 8
- Added `AnalysisJobConcurrencyIntegrationTest` (`@Tag("integration")`) verifying zero duplicate claims across 4 concurrent workers under PostgreSQL `PESSIMISTIC_WRITE`, stale `RUNNING` and `CANCEL_REQUESTED` lease recovery, and (Milestone 2B) targeted executor-rejection release, healthy-worker isolation, cancel/complete race protection, and multi-worker saturation recovery.
- Replaced global `recoverStaleJobs(Duration.ZERO)` on executor rejection in `AnalysisJobWorker` with owner-checked, `PESSIMISTIC_WRITE`-locked `releaseRejectedJob(jobId, workerId)`, and added a positive-duration guard to `recoverStaleJobs(...)`.
- **(Milestone 2C)** Removed unscoped `currentUserOrNull()` fallbacks in `AnalysisController` so all `/api/analysis/**` endpoints require an authenticated user (`401`) and enforce owner scoping (`404` on cross-user access). Standardized all `/api/v1/*` exception handlers in `GlobalExceptionHandler` onto `ErrorEnvelope`, added `IllegalStateException` → `409 CONFLICT`, and sanitized error messages against credentials, filesystem paths, SQL snippets, and internal class names.
- Set `spring.jpa.open-in-view: false` in `application.yml` (eliminated Hibernate startup warning).
- Executed live Docker 29.5.3 container probe confirming non-root `uid=65534(nobody)`, read-only rootfs (`Read-only file system`), and writable `/tmp` (`TMP_RW_OK`).

## Open Issues & Risks by Severity

### BLOCKER
- None for API, persistence, PDF reporting, or background job queue.

### HIGH
- **Online-mode egress firewalling**: When `allowNetwork = true`, deployments must block container access to RFC1918 private ranges, loopback, link-local, and cloud metadata endpoints (`169.254.169.254`) via host firewall / Docker network policy / Kubernetes NetworkPolicy. `upgradeguard.validation.enabled` remains `false` by default (ADR-006).
- **Full end-to-end live Maven validation inside Docker image**: The Docker isolation flags were verified live against Docker `29.5.3`; running a complete Maven build inside the `maven:3.9.9-eclipse-temurin-*` image remains a deployment-time check.

### MEDIUM
- **Base image digest pinning**: `DockerValidationCommandBuilder` pins version tags (`maven:3.9.9-eclipse-temurin-{11,17,21}`) rather than immutable SHA-256 digests (digest values must be pulled and pinned per deployment registry, never invented).
- **Type-aware overload resolution (Milestone 3)**: `SourceCodeAnalyzer` infers lexical argument types (primitives, wrappers, `java.lang.*`, imported/same-package types, arrays, casts, `new` expressions, `null`, class literals) and static vs instance targets; `MethodApiMetadata` parses full JVM descriptor parameter/return types and `ACC_VARARGS`; `ApiUsageAnalyzer` checks parameter-type overload matching, varargs/arrays, hierarchy inheritance (parent classes & interfaces), return-type changes, static/instance modifier flips, and `public` → `protected` visibility reduction. When argument types are unresolved and another overload exists, it reports `INSUFFICIENT_EVIDENCE` (`UNKNOWN` confidence) rather than inventing a breaking change.
- **Remaining analyzer accuracy limits**: Full JavaParser SymbolSolver type inference across deeply chained method calls, generics/wildcards erasure, and external JDK/transitive subtype assignability remain outside the lightweight pure-JDK analyzer.
- **Custom remote Maven repositories**: `ValidationRequest` does not yet expose arbitrary per-request mirror URLs.

### LOW
- **PDF font glyph coverage**: PDFBox uses standard Helvetica WinAnsi (non-Latin scripts/emoji safely become `?`).
- **Mockito dynamic agent loading warning** on JDK 21+ and pre-existing deprecation warning in `LocalRepositoryModelResolver.java`.
- **Live Maven Central / GitHub `@Tag("network")` tests** were not executed.
