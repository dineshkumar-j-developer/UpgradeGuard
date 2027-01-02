# Final Security Verification Pass Report

**Repository:** `upgradeguard-backend`  
**Branch:** `main`  
**Verification Date:** 2027-01-02  
**`upgradeguard-prototype` Modified:** No  
**ADR-006 Gate (`upgradeguard.validation.enabled`):** Remains `false`

---

## Executive Summary

| Finding | Final Status | Evidence |
|---|---|---|
| **UG-SEC-001** — Cross-user authorization / IDOR | **VERIFIED** | Real PostgreSQL 18 + real HTTP `SecurityFilterChain` two-user test (`SecurityVerificationIntegrationTest.twoUserHttpIsolationAcrossProjectsRepositoriesAnalysesFindingsPdfAndJobs`) passed. All cross-user attempts returned `404` without leaking existence; unauthenticated returned `401`. |
| **UG-SEC-004** — Concurrent active-job quotas | **VERIFIED** | **Defect found & fixed:** `submitJob` ran count+insert without a lock under `READ_COMMITTED`. Fixed with PostgreSQL transaction-scoped `pg_advisory_xact_lock(7418529630147)` (zero schema migration). Verified with 10 simultaneous threads: exactly 5 succeeded, 5 rejected; cancelling 1 freed a slot immediately. |
| **UG-SEC-011** — Encryption key rotation | **PARTIALLY VERIFIED** | Versioned AES-GCM (`v1:<keyId>:<base64>`), GCM AAD binding, legacy unversioned decryption, and rotation helpers pass unit tests. **Finding:** `rotateToActiveKey` / `needsRotation` are library helpers only and are **not** yet wired to an automated migration/re-encryption workflow. |
| **UG-SEC-002** — Managed repository mount security / TOCTOU | **PARTIALLY VERIFIED** | Arbitrary host paths removed from `ValidationRequest` (`managedRepositoryId` only). Added immediate pre-mount symlink + `toRealPath()` re-verification in `DockerMavenValidationRunner` right before container launch to narrow the TOCTOU window. Full OS-level TOCTOU elimination on mutable shared roots requires host-level write isolation or per-job immutable snapshots. |
| **UG-SEC-003** — Network egress isolation | **PARTIALLY VERIFIED** | Offline mode (`--network=none`) verified **live** in Docker `29.5.3` (`169.254.169.254` and `1.1.1.1` both `Network unreachable`). Online-mode isolated egress proxy/firewalling is **BLOCKED** pending target deployment infrastructure (not available locally). |
| **UG-SEC-010** — Hostile build container isolation | **PARTIALLY VERIFIED** | Live Docker `29.5.3` probe verified `uid=65534(nobody)`, `--cap-drop=ALL`, `no-new-privileges`, `--read-only` rootfs (`Read-only file system`), writable `/tmp` tmpfs (`noexec,nosuid`), `--ipc=none`, `--ulimit`, CPU/memory/PID caps. Host daemon reports `SecurityOptions=[name=seccomp,profile=builtin name=cgroupns]` (not rootless, no AppArmor on Docker Desktop Windows/WSL2). Rootless Docker / AppArmor / custom seccomp / gVisor verification is **BLOCKED** pending Linux production host. |

---

## Defects Discovered & Targeted Fixes Made

1. **`AnalysisJobService.submitJob` Quota Race Condition (UG-SEC-004)**
   - **Defect:** `countByOwnerUserIdAndStatusIn` + `countByStatusIn` + `saveAndFlush` executed without serialization under PostgreSQL `READ_COMMITTED`, allowing concurrent submissions to bypass per-user/global active-job quotas.
   - **Fix:** Added `acquireQuotaAdvisoryLock()` using `SELECT pg_advisory_xact_lock(7418529630147)` via `@PersistenceContext EntityManager` inside `submitJob(...)` (`AnalysisJobService.java`). No schema migration required; lock releases automatically on commit/rollback.

2. **`DockerMavenValidationRunner` Pre-Mount Re-Verification (UG-SEC-002)**
   - **Defect:** `optionalLocalRepoDir` was validated once in `ManagedRepositoryPathResolver` prior to snapshot staging; a concurrent swap to a symlink before `commandExecutor.execute(...)` could narrow-race the mount.
   - **Fix:** Added an immediate `!Files.isSymbolicLink`, `isDirectory(NOFOLLOW_LINKS)`, and `toRealPath().equals(toAbsolutePath().normalize())` check right before invoking `commandExecutor.execute(...)` (`DockerMavenValidationRunner.java`).

3. **`AuthAndOwnershipIntegrationTest` CSRF Header Alignment (UG-SEC-006)**
   - **Defect:** Existing integration test passed `null, null` for `Origin`/`Referer` to `authService.refresh(...)`, which the stricter UG-SEC-006 CSRF policy now intentionally rejects.
   - **Fix:** Added explicit assertion that `null, null` throws `ForbiddenException`, and passed allowed origin `"http://localhost:5173"` for valid rotation/reuse-detection assertions.

---

## Exact Commands & Test Results

| Verification Check | Exact Command | Exit Code | Run | Passed | Failed | Errors | Skipped |
|---|---|---:|---:|---:|---:|---:|---:|
| Default unit & controller suite | `.\mvnw.cmd test -B` | `0` | 276 | 276 | 0 | 0 | 0 |
| PostgreSQL 18.7 integration suite (`ug-sec-verify-pg`) | `$env:DB_URL="jdbc:postgresql://localhost:5439/upgradeguard_test"; .\mvnw.cmd test -B "-Dgroups=integration" "-Dsurefire.excludedGroups=network,docker"` | `0` | 13 | 13 | 0 | 0 | 0 |
| Live Docker `29.5.3` isolation & offline egress probe | `docker run --rm --user 65534:65534 --cap-drop=ALL --security-opt=no-new-privileges --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m --ipc=none --ulimit core=0:0 --ulimit nofile=1024:1024 --ulimit nproc=64:64 --cpus=1.0 --memory=256m --memory-swap=256m --pids-limit=64 --network=none alpine:3.20 ...` | `0` | 1 | 1 | 0 | 0 | 0 |

### Tests Not Executed & Why
- **Live online-mode container egress proxy/firewall tests (`@Tag("network")`):** Not executed; no isolated egress proxy or host firewall policy exists in this local Windows/Docker Desktop environment (**BLOCKED**).
- **Rootless Docker / AppArmor / custom seccomp / gVisor runtime enforcement:** Local daemon is Docker Desktop `29.5.3` (`SecurityOptions=[name=seccomp,profile=builtin name=cgroupns]`, non-rootless, no AppArmor) (**BLOCKED**).
- **Automated re-encryption migration for `TokenEncryptionService.rotateToActiveKey`:** No scheduled/CLI re-encryption workflow currently exists; helpers are unit-tested only.

---

## Remaining Deployment-Dependent Risks & Prerequisites

1. Keep `upgradeguard.validation.enabled=false` (ADR-006) until target Linux environment verifies isolated egress firewalling, rootless Docker or gVisor/microVM runtime, and custom seccomp/AppArmor profiles.
2. Mount `upgradeguard.validation.managed-repositories-root` with OS permissions preventing untrusted writes to eliminate residual filesystem TOCTOU.
3. Wire `TokenEncryptionService.rotateToActiveKey(...)` into a controlled admin/maintenance job when key rotation is scheduled.
4. Provision a distributed Redis `AuthRateLimiter.RateLimitStore` adapter for horizontally scaled multi-instance deployments.
5. Complete credential rotation and approved Git history cleanup for the historical `upgradeguard-backend.zip` archive noted in `SECURITY_REMEDIATION_MILESTONE_2A.md`.
