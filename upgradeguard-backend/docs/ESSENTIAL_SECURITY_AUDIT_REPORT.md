# Essential Security Audit Report — UpgradeGuard Backend

**Repository:** `upgradeguard-backend`  
**Branch:** `main`  
**Audit Date:** 2027-01-02  
**`upgradeguard-prototype` Modified:** No  
**ADR-006 Gate (`upgradeguard.validation.enabled`):** `false` (secure default)

---

## Final Verdict

> **READY** for **academic demonstration and controlled deployment** (with `upgradeguard.validation.enabled=false`).  
> **NOT READY** for **untrusted, multi-tenant online Docker build execution** until deployment-host egress firewalling and Linux container sandboxing (rootless Docker / AppArmor / custom seccomp / gVisor) are configured and tested on the target host.

---

## 1. Essential Security Requirements Checklist

| # | Category & Requirement | Status | Implementation Files | Test Evidence |
|---|---|---|---|---|
| **1.1** | Passwords securely hashed (BCrypt cost 12) | **VERIFIED** | `SecurityConfig.java` (`BCryptPasswordEncoder(12)`) | `AuthAndOwnershipIntegrationTest` (`13/13` PG integration suite) |
| **1.2** | JWT signature, expiry, issuer, audience, token type, `alg=HS256`, `jti`, `iat`, `sub` validated | **VERIFIED** | `JwtService.java`, `JwtAuthenticationFilter.java`, `CustomUserDetailsService.java` | `JwtServiceTest`, `ComprehensiveSecurityRemediationTest` (`ugSec007`, `ugSec008`) |
| **1.3** | Refresh token rotation & reuse detection | **VERIFIED** | `AuthService.java`, `RefreshTokenRepository.java` | `AuthAndOwnershipIntegrationTest.shouldRotateRefreshTokenAndRevokeFamilyOnReuse` |
| **1.4** | Protected endpoints reject unauthenticated requests (`401`) | **VERIFIED** | `SecurityConfig.java`, `AnalysisController.java`, `ValidationController.java` | `SecurityVerificationIntegrationTest`, `AnalysisHistoryControllerTest` |
| **2.1** | Cross-user ownership enforced across projects, repositories, analyses, history, findings, PDF reports, jobs | **VERIFIED** | `ProjectService.java`, `ProjectOwnershipService.java`, `RepositoryConnectionService.java`, `AnalysisPersistenceService.java`, `AnalysisJobService.java`, `AnalysisPdfReportController.java`, `AnalysisFindingsV1Controller.java` | `SecurityVerificationIntegrationTest.twoUserHttpIsolationAcrossProjectsRepositoriesAnalysesFindingsPdfAndJobs` (PostgreSQL 18 + real HTTP filter chain), `LegacyProjectOwnershipSecurityTest` |
| **2.2** | No residual unscoped analysis/project/repository query methods | **VERIFIED** | `AnalysisRunRepository.java`, `AnalysisPersistenceService.java`, `ProjectRepository.java` | Verified via source inspection; unscoped `findByAnalysisId`/`getByAnalysisId`/`findHistory`/`deleteByAnalysisId` removed |
| **3.1** | Input validation & reasonable payload/resource limits | **VERIFIED** | `ValidationRequest.java`, `ValidationResourceLimits.java`, `ValidationQuotaGuard.java` | `ComprehensiveSecurityRemediationTest#ugSec004`, `ValidationControllerTest` |
| **3.2** | Secrets/tokens/credentials redacted from logs, API errors, and reports | **VERIFIED** | `GlobalExceptionHandler.java`, `DependencyContextGraphApiService.java`, `ProcessDockerCommandExecutor.java` | `GlobalExceptionHandlerTest` |
| **3.3** | GitHub API responses bounded (per-response bytes, tree items, dirs, depth, total bytes, duration) | **VERIFIED** | `BoundedResponseReader.java`, `GitHubClient.java`, `GitHubService.java` | `ComprehensiveSecurityRemediationTest#ugSec009`, `GitHubClientTest` |
| **3.4** | Stored GitHub tokens encrypted with AES-256-GCM (versioned envelope + AAD) | **PARTIALLY VERIFIED** | `TokenEncryptionService.java` | `ComprehensiveSecurityRemediationTest#ugSec011`, `GitHubAppSecurityTest` (helpers exist; automated re-encryption workflow not wired) |
| **4.1** | No arbitrary user-controlled host filesystem paths in `ValidationRequest` | **VERIFIED** | `ValidationRequest.java`, `ManagedRepositoryPathResolver.java` | `ComprehensiveSecurityRemediationTest#ugSec002` |
| **4.2** | Canonical `toRealPath()` containment & symlink rejection | **PARTIALLY VERIFIED** | `ManagedRepositoryPathResolver.java`, `DockerMavenValidationRunner.java` | Pre-mount re-check narrows TOCTOU; symlink test passes on symlink-capable OS (skipped gracefully on restricted Windows). Full OS-level TOCTOU immunity requires host directory write restrictions |
| **5.1** | Docker builds run non-root, dropped caps, `no-new-privileges`, read-only rootfs, restricted `/tmp`, `--ipc=none`, `--ulimit`, CPU/mem/PID/timeout caps | **VERIFIED** | `DockerValidationCommandBuilder.java`, `DockerMavenValidationRunner.java` | Live Docker `29.5.3` probe (`uid=65534(nobody)`, `Read-only file system`, `TMP_OK`) + `DockerValidationCommandBuilderTest` |
| **5.2** | Container cancellation and cleanup | **VERIFIED** | `AnalysisJobService.java`, `DockerMavenValidationRunner.java` | `DockerMavenValidationRunnerTest`, `AnalysisJobServiceTest` |
| **5.3** | Offline mode (`--network=none`) prevents network access | **VERIFIED** | `ValidationResourceLimits.java`, `EgressPolicyValidator.java` | Live Docker `29.5.3` probe (`169.254.169.254` and `1.1.1.1` both `Network unreachable`) |
| **5.4** | Online-mode egress firewalling & Linux sandbox (rootless/AppArmor/gVisor) | **BLOCKED** | `EgressPolicyValidator.java`, `docker-seccomp-maven.json` | Not verified locally (Docker Desktop Windows/WSL2 is non-rootless, no AppArmor, no egress proxy) |
| **6.1** | Concurrent submissions cannot bypass per-user/global job quotas | **VERIFIED** | `AnalysisJobService.java` (`pg_advisory_xact_lock(7418529630147)`), `AnalysisJobRepository.java` | `SecurityVerificationIntegrationTest.concurrentSubmissionsCannotBypassPerUserActiveJobQuotaAndCancelReleasesSlot` (10 threads -> 5 pass / 5 reject / cancel frees slot) |
| **6.2** | Claiming, cancellation, retries, executor rejection, stale-job recovery preserve state | **VERIFIED** | `AnalysisJobService.java`, `AnalysisJobWorker.java` | `AnalysisJobConcurrencyIntegrationTest`, `AnalysisJobWorkerRejectionTest` |
| **7.1** | Centralized exception handling hides stack traces, SQL, paths, and secrets | **VERIFIED** | `GlobalExceptionHandler.java` | `GlobalExceptionHandlerTest`, `AnalysisHistoryControllerTest` |
| **7.2** | Auth endpoints rate-limited (bounded keys, TTL sweep, fail-closed, trusted-proxy IP) | **PARTIALLY VERIFIED** | `AuthRateLimiter.java`, `ClientIpResolver.java`, `AuthController.java`, `GitHubAuthController.java` | `ComprehensiveSecurityRemediationTest#ugSec005` (single-instance bounded store verified; multi-instance Redis adapter intentionally not added) |
| **7.3** | DB credentials and encryption keys supplied via environment config, not committed | **VERIFIED** | `application.yml`, `application-prod.yml`, `.gitignore` | `git ls-files` confirms zero tracked `.env`, `.zip`, `dataSources.local.xml`, or private key files |

---

## 2. Exact Test Results (This Session)

| Test Suite | Command | Exit Code | Run | Passed | Failed | Errors | Skipped |
|---|---|---:|---:|---:|---:|---:|---:|
| Default unit & controller suite | `.\mvnw.cmd test -B` | `0` | 276 | 276 | 0 | 0 | 0 |
| PostgreSQL 18.7 integration suite | `$env:DB_URL="jdbc:postgresql://localhost:5439/upgradeguard_test"; .\mvnw.cmd test -B "-Dgroups=integration" "-Dsurefire.excludedGroups=network,docker"` | `0` | 13 | 13 | 0 | 0 | 0 |
| Live Docker `29.5.3` isolation & offline egress probe | `docker run --rm --user 65534:65534 --cap-drop=ALL --security-opt=no-new-privileges --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m --ipc=none --ulimit core=0:0 --ulimit nofile=1024:1024 --ulimit nproc=64:64 --cpus=1.0 --memory=256m --memory-swap=256m --pids-limit=64 --network=none alpine:3.20 ...` | `0` | 1 | 1 | 0 | 0 | 0 |

---

## 3. Genuine Defects Found & Targeted Fixes Made

No new defects were discovered during this essential audit pass. Defects discovered in the immediately preceding final verification pass (`AnalysisJobService.submitJob` advisory lock for concurrent quotas, `DockerMavenValidationRunner` pre-mount symlink/canonical re-check, and `AuthAndOwnershipIntegrationTest` CSRF origin header alignment) remain in place and verified.

---

## 4. Remaining Risks That Matter to the Current Project

1. **Historical archive in Git history:** `upgradeguard-backend.zip` was untracked in Milestone 2A, but still exists in older Git history (commit `e6f1c5f`). Rotate any credentials that were present in `.env` and purge from history if/when the repository owner schedules a maintenance window.
2. **Online Docker validation & Linux sandboxing:** Keep `upgradeguard.validation.enabled=false` (ADR-006) unless deployed on a Linux host with egress firewalling and hardened container isolation.
3. **Filesystem TOCTOU on shared managed repo root:** Ensure `upgradeguard.validation.managed-repositories-root` is not writable by untrusted users/processes.
4. **In-memory rate limiter is instance-local:** Acceptable for single-instance academic/controlled deployment; swap in a `RateLimitStore` implementation if scaling horizontally.
5. **Manual key rotation:** `TokenEncryptionService.rotateToActiveKey(...)` exists as a helper but is not connected to an automated migration job.
