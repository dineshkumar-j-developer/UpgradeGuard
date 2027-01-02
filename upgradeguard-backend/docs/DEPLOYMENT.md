# Deployment Guide

## Prerequisites

- Java 21 (JDK for build, JRE for runtime)
- PostgreSQL 15+ (local compose uses `postgres:18` on `127.0.0.1:5433`)
- Docker Engine (optional; required only if `upgradeguard.validation.enabled=true` is enabled after sandbox verification)

## Environment Variables

See [`.env.example`](../.env.example) for the complete list. Required in production:
- `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`
- `JWT_SIGNING_SECRET` (minimum 32 random bytes)
- `JWT_KEY_ID` (active signing key ID, default `v1`) and optional `JWT_PREVIOUS_SECRETS` (`kid1=secret1,kid2=secret2`) for rotation
- `JWT_ISSUER` (default `upgradeguard`) and `JWT_AUDIENCE` (default `upgradeguard-api`)
- `GITHUB_TOKEN_ENCRYPTION_KEY` (Base64-encoded 32-byte key)
- `GITHUB_TOKEN_ENCRYPTION_KEY_ID` (active encryption key ID, default `k1`) and optional `GITHUB_TOKEN_ENCRYPTION_PREVIOUS_KEYS` (`k0=<b64>`) for rotation
- `CORS_ALLOWED_ORIGINS` (explicit allowed frontend origins)
- `AUTH_COOKIE_SECURE=true` (default in `prod` profile; startup fails if `false` in `prod`/`production`)
- `AUTH_CSRF_REQUIRE_ORIGIN=true` (default `true`; rejects cookie-authenticated refresh/logout requests with missing or untrusted `Origin`/`Referer`)
- `AUTH_TRUSTED_PROXIES` (comma-separated reverse-proxy IPs trusted for `X-Forwarded-For` client IP resolution)
- `AUTH_RATE_LIMIT_MAX_KEYS` (default `10000`, `50000` in `prod`) and `AUTH_RATE_LIMIT_FAIL_CLOSED=true`

## Database Migrations

Flyway runs automatically on startup (`spring.flyway.enabled=true`) applying `V1`–`V10` from `classpath:db/migration`. Hibernate runs with `ddl-auto: validate`.

## Worker Deployment

Run a dedicated worker instance with the `worker` profile:
```bash
java -jar upgradeguard.jar --spring.profiles.active=worker
```
Key settings (`application-worker.yml`): `WORKER_ENABLED=true`, `WORKER_CONCURRENCY`, `WORKER_QUEUE_CAPACITY`, `WORKER_POLL_INTERVAL_MS`, `WORKER_LEASE_SECONDS`.

## Docker Container Build

```bash
docker build -t upgradeguard-backend:latest .
```
The runtime image runs as non-root user `upgradeguard` with a `/actuator/health` healthcheck.

## Health Checks

- `GET /actuator/health` (and `/actuator/health/**`) — public liveness/readiness probe (`show-details: never` so internal DB/host details are never leaked).
- `GET /actuator/info` — exposed by Actuator, **requires authentication** under `SecurityConfig` (`401` when unauthenticated).
- The `Dockerfile` `HEALTHCHECK` curls `http://localhost:${PORT:-8080}/actuator/health` for API containers. When running with `SPRING_PROFILES_ACTIVE=worker` (`spring.main.web-application-type: none`), the healthcheck verifies the JVM PID 1 process is alive instead of probing an HTTP port.

## Docker Validation Security & Network Egress

- `upgradeguard.validation.enabled` defaults to `false` (ADR-006 security gate). Do **not** enable untrusted multi-tenant validation without target-environment isolation verification.
- When `allowNetwork = true` is used for online Maven validation, **host-level egress firewalling is required** (Docker network policy, iptables/nftables, or Kubernetes `NetworkPolicy`) to block RFC1918 private networks, loopback (`127.0.0.0/8`), link-local (`169.254.0.0/16`), and cloud metadata endpoints (`169.254.169.254`). Application-level Docker flags alone do not block private egress when networking is enabled.

## Graceful Shutdown

`AnalysisJobWorker` shuts down its poller and waits up to 30s for running jobs to finish during `@PreDestroy`. Any jobs left `RUNNING` after an abrupt crash are automatically recovered once their heartbeat lease (`WORKER_LEASE_SECONDS`) expires. Executor rejections release only the single affected job back to `QUEUED` without consuming a retry.

## Troubleshooting

- **Missing/weak `JWT_SIGNING_SECRET`**: Must be at least 32 bytes; `JwtService` refuses to issue or validate tokens otherwise.
- **Database connection failure**: Flyway and Hibernate (`ddl-auto: validate`) run at startup; if PostgreSQL is unreachable or schema validation fails, the process exits non-zero rather than serving a misleading healthy state.
- **Worker container shows unhealthy**: Ensure `SPRING_PROFILES_ACTIVE=worker` is passed as an environment variable (not only a CLI flag) so the container `HEALTHCHECK` detects worker mode.
