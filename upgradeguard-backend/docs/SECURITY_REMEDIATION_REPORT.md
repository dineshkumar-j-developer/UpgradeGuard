# UpgradeGuard Backend Security Remediation Report

**Source Assessment:** `UpgradeGuard_Backend_Security_Assessment.pdf` (reviewed commit `292c110` on `feature/UG-026-impact-signatures`)  
**Repository:** `upgradeguard-backend` (branch `main`, base commit `55d7f2a`)  
**Remediation Date:** 2027-01-02  
**`upgradeguard-prototype` Modified:** No

---

## Verification Summary

| Command | Exit Code | Run | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|---:|---:|
| `.\mvnw.cmd clean test -B` | `0` | 276 | 276 | 0 | 0 | 0 |

> **Note on Infrastructure-Dependent Tests:** PostgreSQL `@Tag("integration")`, live Docker `@Tag("docker")`, and live network `@Tag("network")` suites are excluded by default Maven Surefire configuration (`excludedGroups=integration,network,docker`). Earlier Milestone 2B–6 verification executed the PostgreSQL 18.7 integration suite (`11/11`) and Docker `29.5.3` container isolation probe; live end-to-end container egress firewalling, Redis-backed distributed rate limiting, custom seccomp/AppArmor/gVisor runtime enforcement, and credential rotation must be verified in the target deployment environment.

---

## Finding-by-Finding Remediation Matrix

### UG-SEC-001 — Cross-User Access / Authorization & IDOR (Critical)
- **Original issue:** Legacy project/repository routes and `AnalysisPersistenceService` exposed unscoped queries/deletes without enforcing authenticated owner IDs.
- **Status at base commit (`55d7f2a`):** Partially fixed before this work (Milestone 2A fixed `ProjectController`, `ProjectService`, `RepositoryConnectionController`, `RepositoryConnectionService`; Milestone 2C removed `currentUserOrNull()` fallbacks in `AnalysisController`). Unscoped methods (`getByAnalysisId`, `findHistory`, `deleteByAnalysisId`) still existed in `AnalysisPersistenceService` and `AnalysisRunRepository`.
- **Root cause:** Residual unscoped service and Spring Data repository methods allowed callers to bypass `ownerUserId` filtering.
- **Changes implemented:**
  - Removed unscoped `findByAnalysisId`, `existsByAnalysisId`, and `deleteByAnalysisId` from `AnalysisRunRepository` (retained `findByAnalysisIdAndOwnerUserId`, added `existsByAnalysisIdAndOwnerUserId`).
  - Removed unscoped `getByAnalysisId`, `findHistory`, and `deleteByAnalysisId` from `AnalysisPersistenceService`; all analysis reads, history listings, findings lookups, PDF downloads, and deletions now strictly require `ownerUserId`.
  - Updated `AnalysisHistoryControllerTest` and `AnalysisPersistenceServiceTest` to verify owner-scoped enforcement and cross-user `404`/`AnalysisNotFoundException` responses.
- **Final status:** **FIXED** (application layer; existing `LegacyProjectOwnershipSecurityTest` + `AnalysisHistoryControllerTest` + `AnalysisPersistenceServiceTest` pass).

### UG-SEC-002 — User-Controlled Host Filesystem Path Mounted into Docker (Critical)
- **Original issue:** `ValidationRequest` accepted arbitrary `localRepositoryPath` strings that could be normalized and mounted into Docker containers, risking host data exposure and symlink escapes.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** Public DTO accepted raw filesystem paths instead of opaque managed identifiers; path checks used `normalize()` without canonical `toRealPath()` containment.
- **Changes implemented:**
  - Replaced `localRepositoryPath` with opaque `managedRepositoryId` (`^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$`) in `ValidationRequest`.
  - Added `ManagedRepositoryPathResolver` enforcing canonical `toRealPath()` containment under `upgradeguard.validation.managed-repositories-root`, rejecting traversal, absolute paths, drive prefixes, null bytes, symlinks, symlinked ancestors, and sensitive host paths (`docker.sock`, `podman.sock`, `containerd.sock`, `crio.sock`, `/`, `/etc`, `/proc`, `/sys`, `/root`, `/var/run`, `/dev`, `/run`).
  - Updated `ValidationOrchestrationService`, `AnalysisOrchestrationService`, and `UpgradeRiskAssessmentOrchestrationService` to resolve `managedRepositoryId` through `ManagedRepositoryPathResolver`.
  - Hardened `DependencyContextGraphApiService.resolveResolverConfig` with symlink rejection, sensitive-path denial, and `toRealPath()` canonicalization for internal callers.
  - Added ADR-006 enforcement + authentication guard in `ValidationController` (`upgradeguard.validation.enabled` defaults to `false`).
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec002_shouldResolveValidManagedRepoAndRejectTraversalAndSensitivePaths`, `ugSec002_shouldRejectSymlinkEscapeWhenSupported` (skips symlink creation gracefully if Windows lacks Developer Mode privileges).
- **Final status:** **FIXED** (public validation API cannot supply arbitrary host paths).

### UG-SEC-003 — Online Validation Network Egress (High)
- **Original issue:** `DockerValidationCommandBuilder` used `--network=bridge` whenever `allowNetwork=true`, and `ValidationResourceLimits.defaults(false)` defaulted `allowNetwork=true`.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** Missing application-level egress gate and SSRF/destination allowlist policy.
- **Changes implemented:**
  - Changed `ValidationResourceLimits.defaults(...)` and `withDefaults(...)` so offline (`allowNetwork=false`, `--network=none`) is the secure default.
  - Updated `ValidationOrchestrationService`, `AnalysisOrchestrationService`, and `UpgradeRiskAssessmentOrchestrationService` to default `offline` to `true` when omitted.
  - Added `EgressPolicyValidator`: rejects unrestricted `bridge`, `host`, and `default` networks; requires `upgradeguard.validation.allow-online=true` and an explicit isolated `upgradeguard.validation.egress-network`; emits optional `HTTP_PROXY`/`HTTPS_PROXY` env vars; blocks loopback, RFC1918, CGNAT, link-local, cloud metadata (`169.254.169.254`, `fd00:ec2::254`, `metadata.google.internal`), multicast, unspecified, IPv4-mapped IPv6, and octal/hex/decimal encoded IPs across all resolved DNS records.
  - Kept `upgradeguard.validation.enabled: false` (ADR-006) in `application.yml` and `application-prod.yml`.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec003_shouldDefaultToOfflineAndBlockUnrestrictedBridgeAndSsrfRanges`.
- **Remaining limitations:** Actual container-layer network firewalling, proxy ACLs, and in-container egress probe tests require target deployment infrastructure.
- **Final status:** **PARTIALLY FIXED** (code policy enforced; deployment firewall/proxy required before enabling online mode).

### UG-SEC-004 — Validation and Analysis Resource Exhaustion (High)
- **Original issue:** CPU/memory were only regex-validated; missing hard numeric caps, payload size bounds, and per-user/global job quotas.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** Lack of centralized numeric resource and payload quota enforcement.
- **Changes implemented:**
  - Added `ValidationQuotaGuard` enforcing numeric bounds on CPUs (`0.25..4.0`), memory (`64m..4g`), PIDs (`32..1024`), timeout (`5..900s`), build file count (`<=128`), single build file bytes (`<=2 MiB`), aggregate build file bytes (`<=16 MiB`), upgrade proposals (`<=50`), user properties (`<=32`), profiles (`<=32`), and `maxContexts` (`<=32`).
  - Added matching Jakarta `@Size`/`@Max` bounds on `ValidationRequest` and `ValidationResourceLimits`.
  - Added per-user (`upgradeguard.jobs.max-active-per-user`, default `5`) and global (`upgradeguard.jobs.max-global-active`, default `100`) active job quotas in `AnalysisJobService` / `AnalysisJobRepository`.
  - Added `--ulimit core=0:0`, `--ulimit nofile=1024:1024`, `--ulimit nproc=<pids>:<pids>` in `DockerValidationCommandBuilder`.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec004_shouldEnforceNumericResourceAndPayloadBounds`.
- **Final status:** **FIXED** (per-request numeric, payload, and active-job quotas enforced; disk/artifact retention quotas remain deployment-managed).

### UG-SEC-005 — In-Memory Auth Rate Limiter Unbounded & Instance-Local (High)
- **Original issue:** `AuthRateLimiter` stored per-key deques in an unbounded `ConcurrentHashMap`, cleaned only on key revisit, lacked distributed store support, and trusted raw `getRemoteAddr()`.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** No cardinality cap, no independent TTL sweep, no distributed SPI, no proxy IP resolver, and missing limits on refresh/logout/OAuth endpoints.
- **Changes implemented:**
  - Rewrote `AuthRateLimiter` with atomic fixed-window counters, explicit TTL, hard `maxKeys` cap (`10000` default / `50000` in `prod`), periodic independent sweeping of expired entries, pluggable `RateLimitStore` SPI (for Redis/distributed stores), and fail-closed outage policy (`upgradeguard.auth.rate-limit-fail-closed=true`).
  - Added `ClientIpResolver` trusting `X-Forwarded-For` only when the socket peer is listed in `upgradeguard.auth.trusted-proxies`.
  - Applied rate limiting to `/api/v1/auth/register`, `/api/v1/auth/login`, `/api/v1/auth/refresh`, `/api/v1/auth/logout`, `/api/v1/github/authorize`, and `/api/v1/github/callback`.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec005_shouldBoundKeyCardinalityEvictExpiredAndFailClosedOnStoreOutage`.
- **Remaining limitations:** Distributed Redis `RateLimitStore` implementation requires provisioning Redis in multi-instance deployments.
- **Final status:** **PARTIALLY FIXED** (bounded, TTL-evicting, fail-closed SPI ready; Redis adapter deployment-dependent).

### UG-SEC-006 — Refresh-Cookie Secure Default & Incomplete Origin/Referer Rejection (High)
- **Original issue:** `AUTH_COOKIE_SECURE` defaulted to `false` and `AuthService.validateCsrfOrigin` allowed requests when both `Origin` and `Referer` were absent.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** Permissive defaults for both cookie `Secure` flag and missing CSRF origin headers.
- **Changes implemented:**
  - Added `src/main/resources/application-prod.yml` defaulting `cookie-secure: true` and `csrf-require-origin: true`.
  - Added `@PostConstruct` startup guard in `AuthController` failing startup when `prod`/`production` profile runs with `cookieSecure=false`.
  - Hardened `AuthService.validateCsrfOrigin` to reject missing/blank, malformed, or non-allowlisted `Origin`/`Referer` values when `csrfRequireOrigin=true`, and normalized scheme/host casing.
  - Preserved `HttpOnly`, `SameSite=Lax`, and `path=/api/v1/auth`.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec006_shouldFailProdStartupOnInsecureCookieAndRejectMissingOrUntrustedOrigin`.
- **Final status:** **FIXED**.

### UG-SEC-007 — JWT Issuer/Audience & Claim Validation (Medium)
- **Original issue:** `JwtService` only checked HMAC signature and `exp`; lacked `iss`, `aud`, `token_type`, `alg`, `typ`, `jti`, `iat` checks and key rotation.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** Minimal custom JWT parsing without header or registered-claim validation.
- **Changes implemented:**
  - Hardened `JwtService` to emit and strictly validate `alg=HS256`, `typ=JWT`, `iss`, `aud`, `token_type=access`, `jti`, `iat`, `exp`, `sub` (UUID), and clock skew (`30s`).
  - Added signing-key rotation via `kid` header (`upgradeguard.auth.jwt-key-id` and `upgradeguard.auth.jwt-previous-secrets`).
  - Added token size bound (`4096` chars) and constant-time signature verification.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec007_shouldValidateClaimsAndSupportKeyRotation` + existing `JwtServiceTest`.
- **Final status:** **FIXED**.

### UG-SEC-008 — JWT Subject-to-User Identity Binding (Medium)
- **Original issue:** `JwtAuthenticationFilter` loaded users by mutable email claim (`claims.email()`) instead of immutable UUID `sub`.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** Filter delegated to `loadUserByUsername(claims.email())` without checking ID consistency.
- **Changes implemented:**
  - Added `CustomUserDetailsService.loadUserById(UUID)` loading directly via `userRepository.findById(userId)`.
  - Updated `JwtAuthenticationFilter` to load by `claims.userId()`, verify `userDetails.isEnabled()` and `Objects.equals(userDetails.id(), claims.userId())`, and clear `SecurityContextHolder` on any mismatch or deleted/disabled user.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec008_shouldLoadByImmutableUserIdNotEmailAndRejectMismatchOrDeletedUser`.
- **Final status:** **FIXED**.

### UG-SEC-009 — GitHub Response & Repository-Tree Processing Bounds (Medium)
- **Original issue:** `GitHubClient` buffered full HTTP responses via `BodyHandlers.ofString()` with no aggregate byte, item, directory, depth, or duration bounds.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** Unbounded response reading and recursive subtree expansion.
- **Changes implemented:**
  - Added `BoundedResponseReader` enforcing streaming byte limits (`2 MiB` per response default) and fast-failing on oversized `Content-Length`.
  - Enforced aggregate tree bounds in `GitHubClient`: max items (`20,000`), max directories (`2,000`), max depth (`32`), max total bytes (`16 MiB`), max wall-clock duration (`30s`), and HTTP connect timeout (`10s`).
  - Removed dead unbounded recursive helper `collectTreeItems`.
  - Enforced build-file count (`128`) and aggregate download size (`16 MiB`) caps in `GitHubService`.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec009_shouldRejectOversizedHttpResponseWithoutExhaustingMemory` + existing `GitHubClientTest`.
- **Final status:** **FIXED**.

### UG-SEC-010 — Additional Isolation for Hostile Build Execution (Medium)
- **Original issue:** No seccomp profile, AppArmor option, ulimits, or alternate runtime (e.g., gVisor) support documented or wired.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** `DockerValidationCommandBuilder` emitted baseline flags only.
- **Changes implemented:**
  - Added baseline seccomp profile `src/main/resources/security/docker-seccomp-maven.json`.
  - Added `--ulimit core=0:0`, `--ulimit nofile=1024:1024`, `--ulimit nproc=<pids>:<pids>`.
  - Added optional deployment-configured `--security-opt=seccomp=<path>`, `--security-opt=apparmor=<profile>`, and `--runtime=<runtime>` flags in `DockerValidationCommandBuilder`.
  - Documented infrastructure-dependent isolation controls (rootless Docker, gVisor/microVM, host AppArmor/SELinux) in `docs/DOCKER_VALIDATION_SECURITY.md`.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec010_shouldEmitUlimitsAndOptionalSeccompAppArmorRuntime`.
- **Final status:** **PARTIALLY FIXED** (backend wiring and seccomp baseline added; enabling rootless/seccomp/gVisor on the host daemon is deployment-dependent).

### UG-SEC-011 — Encryption Key Lifecycle & Rotation (Medium)
- **Original issue:** `TokenEncryptionService` used a single unversioned AES-GCM key with no key ID, rotation helper, or AAD binding.
- **Status at base commit (`55d7f2a`):** Unresolved.
- **Root cause:** Missing envelope versioning and multi-key decryption keyring.
- **Changes implemented:**
  - Upgraded `TokenEncryptionService` to versioned ciphertext envelope `v1:<keyId>:<base64(iv+ciphertext)>` with keyId bound into AES-GCM AAD to prevent key-label tampering.
  - Added multi-key decryption keyring (`upgradeguard.github.token-encryption-key-id`, `upgradeguard.github.token-encryption-previous-keys`).
  - Preserved backward-compatible decryption of legacy unversioned Base64 ciphertexts.
  - Added `rotateToActiveKey(String)` and `needsRotation(String)` helpers for safe offline/online re-encryption.
  - Sanitized exception messages so cryptographic/key metadata is not leaked.
- **Regression tests:** `ComprehensiveSecurityRemediationTest#ugSec011_shouldSupportVersionedEncryptionLegacyDecryptAndRotation` + existing `GitHubAppSecurityTest`.
- **Final status:** **FIXED**.
