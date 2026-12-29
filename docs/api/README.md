# UpgradeGuard API Contract (`/api/v1`)

**Status:** Proposed Production Baseline (aligned with `UG-DOC-03`, `ADR-001`, `ADR-002`, `ADR-008`)  
**Specification:** [`openapi.yaml`](./openapi.yaml)  
**Examples:** [`examples/`](./examples/)

## 1. Conventions
- **Base Prefix:** `/api/v1`
- **Identifiers:** Standard **UUIDv4** strings (`format: uuid`, e.g., `550e8400-e29b-41d4-a716-446655440000`) matching PostgreSQL `UUID` primary keys directly.
- **Naming & Time:** JSON fields use `camelCase`; all timestamps are ISO-8601 UTC (`yyyy-MM-dd'T'HH:mm:ss'Z'`).
- **Success Envelope:**
  ```json
  {
    "data": { ... },
    "meta": {
      "requestId": "660e8400-e29b-41d4-a716-446655440001",
      "pagination": { "page": 0, "size": 50, "totalElements": 158, "totalPages": 4 }
    }
  }
  ```
- **Error Envelope:**
  ```json
  {
    "error": {
      "code": "VALIDATION_ERROR",
      "message": "Human-readable summary.",
      "details": [{ "field": "repositoryUrl", "reason": "must be a valid https://github.com/owner/repo URL" }],
      "requestId": "660e8400-e29b-41d4-a716-446655440001"
    }
  }
  ```

## 2. Authentication & GitHub Authorization
- **Access Token:** 15-minute (`900s`) JWT held **only in frontend memory** (never `localStorage`/`sessionStorage`), sent via `Authorization: Bearer <token>`.
- **Refresh Cookie:** 7-day opaque token in `HttpOnly; SameSite=Lax; Path=/api/v1/auth` cookie (`Secure=true` in production, `Secure=false` in local HTTP dev). Rotated on every `/auth/refresh` with reuse detection.
- **CSRF Protection:** Cookie-consuming `/auth/refresh` and `/auth/logout` validate `SameSite=Lax` + `Origin`/`Referer` allowlist.
- **GitHub Authorization:** `GET /api/v1/github/authorize` and `GET /api/v1/github/callback` implement GitHub App user-authorized OAuth (`Contents: Read`, `Metadata: Read`) with AES-256-GCM encrypted grant storage (`ADR-008`). GitHub tokens are **never** accepted in URLs, returned in responses, or logged.

## 3. Migration Compatibility
Existing unversioned `/api/*` controllers in `upgradeguard-backend` remain untouched during initial `/api/v1/*` rollout and will be deprecated/removed before Week 8 release.
