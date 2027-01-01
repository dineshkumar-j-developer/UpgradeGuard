# Deployment Guide

## Prerequisites

- Java 21 (JDK for build, JRE for runtime)
- PostgreSQL 15+ (local compose uses `postgres:18` on `127.0.0.1:5433`)
- Docker Engine (optional; required only if `upgradeguard.validation.enabled=true` is enabled after sandbox verification)

## Environment Variables

See [`.env.example`](../.env.example) for the complete list. Required in production:
- `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`
- `JWT_SIGNING_SECRET` (minimum 32 random bytes)
- `GITHUB_TOKEN_ENCRYPTION_KEY` (Base64-encoded 32-byte key)
- `CORS_ALLOWED_ORIGINS` (explicit allowed frontend origins)
- `AUTH_COOKIE_SECURE=true` (when served over HTTPS)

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

- `GET /actuator/health` — public liveness/readiness probe (`show-details: never` so internal DB/host details are never leaked).
- `GET /actuator/info` — public info endpoint.

## Graceful Shutdown

`AnalysisJobWorker` shuts down its poller and waits up to 30s for running jobs to finish during `@PreDestroy`. Any jobs left `RUNNING` after an abrupt crash are automatically recovered once their heartbeat lease (`WORKER_LEASE_SECONDS`) expires.
