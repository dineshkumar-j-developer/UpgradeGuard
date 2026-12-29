# ADR-001: Authentication and Authorization Strategy

- **Status:** Proposed (Requires Team Approval)
- **Date:** 2026-12-28 (Revised in Phase 2 Review)
- **Owner:** Member 1 (Backend & Analysis), reviewed by Member 3 (Security) & Member 2 (Frontend)

## Context
UpgradeGuard is a multi-user web application where users create projects, connect GitHub repositories, trigger Maven dependency analyses, and download reports. Currently, `SecurityConfig`, `JwtAuthenticationFilter`, `JwtService`, and `CustomUserDetailsService` are empty stubs, and all endpoints are unauthenticated.

## Problem
How should UpgradeGuard authenticate users, rotate/revoke sessions, prevent CSRF/XSS token theft, and enforce resource-level authorization across all API endpoints?

## Options Considered
1. **In-Memory Short-Lived JWT Access Token + Rotating DB-Backed Refresh Token (`HttpOnly` Cookie)**
   - Access token (15-minute / `900s` lifetime) held **only in frontend memory** (React state/closure; **never** `localStorage` or `sessionStorage`) and sent in `Authorization: Bearer <token>`.
   - Refresh token (opaque 256-bit random secret, 7-day lifetime) stored as a SHA-256 hash in PostgreSQL `refresh_tokens`, delivered in an `HttpOnly` cookie.
2. **Server-Side Stateful HTTP Sessions (Spring Session + PostgreSQL)**
   - Session ID in `HttpOnly` cookie; requires CSRF tokens on all state-changing API endpoints.
3. **Stateless Long-Lived JWT in `localStorage`**
   - Vulnerable to XSS token theft and cannot be revoked on logout or compromise.

## Recommended Decision
Adopt **Option 1** with strict session-security controls:

### 1. Access & Refresh Token Lifecycle
- **Access Token:** 15-minute (`900s`) HS256/RS256 JWT containing `sub` (UUIDv4 `userId`), `role`, `jti`, `iat`, `exp`. Stored **only in browser memory**; lost on full page reload and silently re-issued via `POST /api/v1/auth/refresh`.
- **Refresh Token Rotation & Reuse Detection:**
  - Every `POST /api/v1/auth/refresh` issues a new opaque refresh token, marks the previous row `revoked_at = now()` with `replaced_by_token_id`, and returns a fresh access token.
  - **Reuse Detection:** If a previously rotated/revoked `token_hash` is presented again, the backend immediately revokes the entire `token_family_id` (forcing re-authentication), logs an `audit_events` security alert, and returns `401 Unauthorized`.

### 2. Cookie Configuration & Local Development Behavior
- **Production (`HTTPS`):** `Set-Cookie: ug_refresh=<opaque>; HttpOnly; Secure; SameSite=Lax; Path=/api/v1/auth; Max-Age=604800`.
- **Local Development (`http://localhost:5173` -> `http://localhost:8080`):** `Secure=false` (only in `dev`/`local` profile, never in `prod`), `HttpOnly=true`, `SameSite=Lax`, `Path=/api/v1/auth`. CORS configures `allowCredentials=true` with explicit origin allowlist (`http://localhost:5173`), never `*`.

### 3. CSRF Protection
- Protected API endpoints authenticate via `Authorization: Bearer` header (not cookies), so they are not vulnerable to CSRF.
- Cookie-consuming endpoints (`POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`) are protected by `SameSite=Lax` **plus** strict server-side `Origin` / `Referer` allowlist validation (rejecting cross-origin requests not matching `CORS_ALLOWED_ORIGINS` with `403 Forbidden`).

### 4. Logout, Rate Limiting & Ownership Authorization
- **Logout:** `POST /api/v1/auth/logout` revokes the refresh token family in PostgreSQL and clears the cookie (`Max-Age=0`), returning `204 No Content`.
- **Rate Limiting:** `POST /api/v1/auth/login` and `POST /api/v1/auth/register` are rate-limited per IP and per normalized email (e.g., 10 requests / 15 min -> `429 Too Many Requests` with `Retry-After`).
- **Password Hashing:** Argon2id (or bcrypt cost >= 12).
- **Resource Authorization:** Every project, repository, job, analysis, graph, and report endpoint enforces `owner_user_id == currentUser.id` at the service boundary.

## Advantages and Disadvantages
- **Advantages:** No tokens in `localStorage`; immediate revocation and stolen-token reuse detection; stateless verification on high-frequency API calls.
- **Disadvantages:** Frontend must handle transparent 401/startup silent refresh via `/auth/refresh`.

## Security Implications
- Eliminates IDOR (`UG-008`), `localStorage` XSS token harvesting, and unrevoked session replay.
- `JWT_SIGNING_SECRET` (min 256-bit) must be externalized and fail fast on startup if missing.

## Implementation Impact
- Add `spring-boot-starter-security` to `upgradeguard-backend/pom.xml`.
- Flyway `V3` creates `users` and `refresh_tokens` (with `token_family_id` and `replaced_by_token_id`); `V4` adds `owner_user_id` to `projects` and separated GitHub App tables (`ADR-008`).
- Frontend `api/client.ts` holds access token in memory, sends `credentials: 'include'` only to `/api/v1/auth/*`, and retries once on `401` via `/auth/refresh`.
- Note: Application authentication (UpgradeGuard `users` + JWT/refresh cookie) is strictly separated from GitHub repository authorization (`ADR-008`).
