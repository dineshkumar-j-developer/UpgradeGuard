# Security Remediation — Milestone 2A

**Date:** 2027-01-02  
**Scope:** P0 repository hygiene and legacy project/repository ownership enforcement (no Milestone 2B changes included).

---

## 1. Tracked Archive & Credential Exposure (`upgradeguard-backend.zip`)

### Vulnerability Description
A binary archive (`upgradeguard-backend.zip`, 1,249,537 bytes, 924 entries) was committed to Git in commit `e6f1c5f` (`status:Completed essential backend works`). Metadata inspection confirmed that the archive contains:
- `upgradeguard-backend/.env` (169 bytes)
- `upgradeguard-backend/.idea/dataSources.local.xml` (760 bytes)

### Root Cause
There was no root `.gitignore` excluding `.env` files, backup archives, or local IDE data source files.

### Exposed Credential Categories (No Values Printed or Copied)
Inside `upgradeguard-backend/.env`, the following keys were present and **populated**:
- `POSTGRES_DB` (database name)
- `POSTGRES_USER` (database username)
- `POSTGRES_PASSWORD` (database password)
- `PGADMIN_DEFAULT_EMAIL` (pgAdmin login email)
- `PGADMIN_DEFAULT_PASSWORD` (pgAdmin login password)

Additionally, `upgradeguard-backend/.idea/dataSources.local.xml` contains IntelliJ local database data source metadata.

### Implemented Correction
- Removed `upgradeguard-backend.zip` from Git tracking with `git rm --cached upgradeguard-backend.zip` (working backend source files were untouched).
- Added a root [`.gitignore`](../../.gitignore) ignoring `.env`, `.env.*` (with `!.env.example` exceptions), `/upgradeguard-backend.zip`, `*.tar.gz`, `**/.idea/dataSources.local.xml`, and `**/.idea/workspace.xml`.

### Required Credential Rotation
Treat the populated values from commit `e6f1c5f` as potentially exposed:
1. Rotate `POSTGRES_PASSWORD` for any database initialized with that `.env`.
2. Rotate `PGADMIN_DEFAULT_PASSWORD` (and update `PGADMIN_DEFAULT_EMAIL` if reused elsewhere).
3. Review local IDE data source configuration and regenerate/update any stored credentials.

### Git History Cleanup Recommendation
- `upgradeguard-backend.zip` was introduced in commit `e6f1c5f`.
- **Shared history was NOT rewritten** and no force-push was performed.
- **Recommendation:** With explicit repository-owner approval, coordinate a maintenance window to purge `upgradeguard-backend.zip` from Git history using `git filter-repo --path upgradeguard-backend.zip --invert-paths`, force-push updated branches, and require all collaborators to re-clone or reset onto the rewritten history.

---

## 2. Legacy Project & Repository Ownership Vulnerabilities (BOLA / IDOR)

### Vulnerability Description
Legacy endpoints under `/api/projects/**` and `/api/projects/{projectId}/repositories` accepted any authenticated JWT and performed unscoped database operations without checking `owner_user_id`.

### Root Cause
- `ProjectController` and `RepositoryConnectionController` did not inject `@AuthenticationPrincipal AuthenticatedUser`.
- `ProjectService` called unscoped `findAll()`, `findById(id)`, and `delete(project)`.
- `RepositoryConnectionService` called unscoped `projectRepository.existsById(projectId)`.

### Implemented Correction
- **`Project`**: Added owner-scoped constructor `Project(UUID ownerUserId, String name, String description, String repositoryUrl)`.
- **`ProjectRepository`**: Added `findByOwnerUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(UUID ownerUserId)`.
- **`ProjectService`**: Removed all unscoped operations; every method now requires a non-null `ownerUserId`, filters by `ownerUserId` and `deletedAt IS NULL`, soft-deletes via `markDeleted(Instant.now())`, and throws generic `ProjectNotFoundException("Project not found: " + id)` (`404 NOT_FOUND`) for missing or non-owned IDs so project existence is not leaked.
- **`ProjectController`**: Injected `@AuthenticationPrincipal AuthenticatedUser user` on every endpoint, enforcing non-null user (`401 UNAUTHORIZED` via `UnauthorizedException`) and passing `user.id()` to `ProjectService`.
- **`RepositoryConnectionService`**: Removed unscoped `existsById(projectId)`; both `connectRepository` and `getRepositoriesByProject` now require `ownerUserId` and verify `projectRepository.existsByIdAndOwnerUserIdAndDeletedAtIsNull(projectId, ownerUserId)`, returning `404 NOT_FOUND` otherwise.
- **`RepositoryConnectionController`**: Injected `@AuthenticationPrincipal AuthenticatedUser user` on both endpoints and enforced `user != null`.

### API Compatibility Impact
- `/api/v1/*` endpoints and `upgradeguard-frontend` are **completely unchanged**.
- Legacy `/api/projects/**` and `/api/projects/{projectId}/repositories` routes remain available for backward compatibility, now strictly scoped to the authenticated owner (returning `404` on cross-user access and `401` if unauthenticated).

### Regression Tests Added
- [`LegacyProjectOwnershipSecurityTest.java`](../src/test/java/com/upgradeguard/security/LegacyProjectOwnershipSecurityTest.java):
  - User A cannot retrieve, update, or delete User B's project (`404`, no mutation).
  - User A's project listing returns only User A's projects (never calls `findAll()`).
  - User A cannot list or connect repositories on User B's project (`404`, no query/save).
  - Owner can retrieve and soft-delete own legacy project.
  - Direct service calls reject cross-user access with `ProjectNotFoundException`.
  - Unauthenticated requests remain rejected with `401`.
  - Owner-scoped `/api/v1/projects` endpoints remain operational for the owner and return `404` for other users.

### Remaining Security Limitations (Deferred Beyond Milestone 2A)
- **Milestone 2B (not started):** `AnalysisJobWorker.java:104` still calls `jobService.recoverStaleJobs(Duration.ZERO)` on `RejectedExecutionException`.
- **`AnalysisController`** still contains conditional unscoped fallback paths when `currentUserOrNull()` is `null` (protected at runtime by `SecurityConfig`, but deferred because existing `standaloneSetup` tests expect unauthenticated calls).
- **Local `upgradeguard-backend.zip` file** still exists on disk as an untracked file so nothing was silently deleted outside Git index; delete it manually after confirming no needed local backup resides inside.
- **`GlobalExceptionHandler`** error-envelope inconsistency on `/api/v1/*` and unsanitized `handleAnalysisNotFound` message remain open for Milestone 2B/2C.
