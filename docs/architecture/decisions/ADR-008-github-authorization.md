# ADR-008: GitHub Authorization and Repository Access Strategy

- **Status:** Proposed (Requires Team Approval)
- **Date:** 2026-12-28 (Revised in Phase 2 Final Corrections)
- **Owner:** Member 1 (Backend) & Member 3 (Security)

## Context
The canonical `GitHubClient` currently relies on a single global `GITHUB_TOKEN` environment variable and unconditionally sends `Authorization: Bearer ${github.token}` on every request. In a multi-user production application, users must authorize UpgradeGuard to access their public and private GitHub repositories without sharing a developer PAT, and GitHub App installation (account/org-level) must be cleanly separated from user authorization (user-to-server OAuth).

## Problem
How should UpgradeGuard separate GitHub App installation from user OAuth authorization, mint least-privilege installation tokens, store credentials safely, and handle expiration, revocation, and access revalidation?

## Options Considered
1. **GitHub App (Separated App Installation + User-to-Server OAuth + Scoped Installation Tokens)**
   - **Installation** grants UpgradeGuard access to specific repositories on a GitHub account/organization.
   - **User Authorization (OAuth)** proves the UpgradeGuard user's GitHub identity and repository permissions.
   - **App JWT -> Scoped Installation Access Token** mints short-lived (1h) tokens restricted to the specific repository and `contents: read`, `metadata: read`.
2. **GitHub OAuth App (`repo` scope)**
   - Grants broad read/write access to all user-accessible repositories—violating least privilege.
3. **User-Pasted Personal Access Tokens (PATs)**
   - High friction, over-privileged, and risky to store long-term.

## Recommended Decision
Adopt **Option 1 (GitHub App with Separated Installation, User OAuth, and Scoped Installation Tokens)**:

### 1. Separated Flows
1. **GitHub App Installation Flow:**
   - User installs the UpgradeGuard GitHub App on GitHub (`https://github.com/apps/<app-slug>/installations/new`) and selects specific repositories (or all repositories).
   - GitHub redirects to `GET /api/v1/github/callback?installation_id=...&setup_action=install` (or triggers OAuth if `Request user authorization (OAuth) during installation` is enabled).
2. **User Authorization & State Validation Flow:**
   - Authenticated UpgradeGuard user initiates `GET /api/v1/github/authorize`.
   - Backend generates a 256-bit cryptographic `state` nonce, stores `(state_hash, user_id, expires_at)` in `github_oauth_states` (or signed `HttpOnly` cookie, 10-min TTL), and returns `authorizationUrl`.
   - GitHub redirects to `GET /api/v1/github/callback?code=...&state=...&installation_id=...`.
   - Backend validates `state` (single-use, matches authenticated `user_id`), exchanges `code` server-side for the user-to-server OAuth token (`ghu_...` + `ghr_...`), and verifies the user's installations via `GET /user/installations`.
3. **User-to-Installation Association & Repository Selection:**
   - Backend upserts `github_installations` (`github_installation_id`, `account_login`, `account_type`, `status`) and links `user_github_grants` (`user_id`, `installation_id`, encrypted user OAuth tokens).
   - On `POST /api/v1/projects/{projectId}/repositories`, backend verifies that:
     1. The current user owns `projectId`.
     2. The user's linked installation includes the target `provider_repository_id`.
     3. The user's OAuth token (or installation check) confirms the user has read permission on that repository.

### 2. App JWT & Scoped Installation Access Token Minting
- **App JWT:** Backend signs a short-lived RS256 JWT (max 10 minutes; `iat = now - 60s`, `exp = now + 540s`, `iss = GITHUB_APP_ID`) using `GITHUB_APP_PRIVATE_KEY` (injected via secret manager, never stored in DB).
- **Scoped Installation Token:** When fetching metadata, tree, or source archives for a specific repository, backend/worker calls:
  `POST https://api.github.com/app/installations/{installation_id}/access_tokens`
  with body:
  ```json
  {
    "repositories": ["<repository_name>"],
    "permissions": { "contents": "read", "metadata": "read" }
  }
  ```
- Installation tokens (1-hour lifetime) are kept **in memory only** for the duration of the API call or worker job stage and are **never persisted** to PostgreSQL or logs.

### 3. Encryption, Expiration, Revocation & Access Revalidation
- **Encryption at Rest:** User OAuth access/refresh tokens in `user_github_grants` are encrypted with **AES-256-GCM** using `GITHUB_TOKEN_ENCRYPTION_KEY` (externalized 256-bit key).
- **Expiration & Refresh:** User OAuth tokens (8h) are refreshed automatically using the encrypted refresh token before expiry; if refresh fails, grant status becomes `EXPIRED` and user must re-authorize.
- **Revocation & Revalidation:**
  - Before every `POST /repositories/{id}/analyses` and worker `SOURCE_ACQUISITION` stage, backend re-validates that `github_installations.status == 'ACTIVE'` and the repository is still accessible under the installation.
  - If GitHub returns `401`/`403`/`404` for an installation or repository, `repository_connections.connection_status` is updated to `REVOKED` and analysis is blocked (`403`/`422`).
- **Rate-Limit Handling:** `GitHubClient` inspects `X-RateLimit-Remaining`, `X-RateLimit-Reset`, and `Retry-After`. `403`/`429` rate-limit responses transition worker jobs to `RETRY_WAIT` or return `429 Too Many Requests` to interactive callers. Blank/unconfigured tokens never emit `Authorization: Bearer `.

## Advantages and Disadvantages
- **Advantages:** Strict separation of app installation vs. user authorization; per-repository read-only installation tokens; zero long-lived write tokens.
- **Disadvantages:** Requires GitHub App configuration (`GITHUB_APP_ID`, `GITHUB_APP_PRIVATE_KEY`, `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET`).

## Security Implications
- Prevents confused-deputy attacks (a user cannot connect another user's installation ID without OAuth verification via `/user/installations`).
- Minimizes blast radius via single-repository scoped 1-hour installation tokens.

## Implementation Impact
- Flyway `V4` creates `github_installations`, `user_github_grants`, and `github_oauth_states`, and links `repository_connections.installation_id` + `grant_id`.
- `docs/api/openapi.yaml` defines `/api/v1/github/authorize`, `/api/v1/github/callback`, and `/api/v1/github/installations`.
