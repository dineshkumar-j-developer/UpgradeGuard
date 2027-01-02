# Background Analysis Jobs & Worker Management

This document describes UpgradeGuard's durable, PostgreSQL-backed background analysis job system (`com.upgradeguard.analysis.job`).

## Lifecycle & Valid State Transitions

Statuses: `QUEUED`, `RUNNING`, `COMPLETED`, `FAILED`, `CANCEL_REQUESTED`, `CANCELLED`.

- `QUEUED` → `RUNNING`, `CANCELLED`, `FAILED`
- `RUNNING` → `COMPLETED`, `FAILED`, `CANCEL_REQUESTED`, `CANCELLED`, `QUEUED` (stale-lease recovery)
- `CANCEL_REQUESTED` → `CANCELLED`, `FAILED`, `COMPLETED`
- Terminal states (`COMPLETED`, `FAILED`, `CANCELLED`) cannot transition further.

## Database Migration

- `src/main/resources/db/migration/V10__create_analysis_jobs.sql` creates `analysis_jobs` with status/progress check constraints, foreign keys to `users` and `dependency_snapshots` (`ON DELETE SET NULL`), and indexes for queue claiming (`status, created_at`), owner listing (`owner_user_id, created_at DESC`), stale-job recovery (`status, last_heartbeat_at`), and retry chains (`parent_job_id`).

## Worker Execution Architecture

- `AnalysisJobWorker` uses a bounded `ThreadPoolExecutor` (`ArrayBlockingQueue`) with graceful `@PreDestroy` shutdown.
- Configuration (`application-worker.yml`):
  - `upgradeguard.worker.enabled` (default `false`; `true` in `worker` profile)
  - `upgradeguard.worker.concurrency` (default `2`)
  - `upgradeguard.worker.queue-capacity` (default `20`)
  - `upgradeguard.worker.poll-interval-ms` (default `2000`)
  - `upgradeguard.worker.lease-seconds` (default `120`)
- Workers claim jobs atomically using `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`findQueuedForClaim`) so duplicate execution across concurrent workers is prevented.
- **Executor Rejection Handling (Milestone 2B)**: If a worker's bounded `ThreadPoolExecutor` throws `RejectedExecutionException` after claiming a job, `AnalysisJobWorker` calls `AnalysisJobService.releaseRejectedJob(jobId, workerId)` instead of global stale-job recovery. Using a `PESSIMISTIC_WRITE` row lock (`findByJobIdForUpdate`), only that specific job is released back to `QUEUED` (without incrementing `retryCount`) if and only if it is still owned by `workerId` and still `RUNNING`. If the job transitioned to `CANCEL_REQUESTED`, cancellation is confirmed (`CANCELLED`) rather than resurrecting the job. Completed, failed, cancelled, or reassigned claims are never overwritten, and healthy active jobs on other workers remain completely untouched.
- **Stale-Job Recovery**: `AnalysisJobService.recoverStaleJobs(Duration leaseDuration)` rejects zero or negative durations (`IllegalArgumentException`) and recovers only jobs whose heartbeat genuinely exceeded the configured positive lease duration (`WORKER_LEASE_SECONDS`).
- Jobs execute via the existing `AnalysisOrchestrationService.runAnalysis(request, ownerUserId, progressListener)` — no analysis logic is duplicated.

## Progress Tracking

Progress updates and worker heartbeats are emitted strictly at actual pipeline stages:
`DISCOVERY` (5%) → `ORIGINAL_GRAPH_RESOLUTION` (15%) → `UPGRADE_SIMULATION` (30%) → `GRAPH_COMPARISON` (45%) → `IMPACT_SIGNATURES` (55%) → `SOURCE_AND_API_ANALYSIS` (65%) → `CONTEXT_REDUCTION` (72%) → `DOCKER_VALIDATION` (82%) → `RISK_ASSESSMENT` (92%) → `PERSISTENCE` (98%) → `COMPLETED` (100%).

## Cancellation & Retry

- **Queued cancellation**: transitions immediately to `CANCELLED`; never executes.
- **Running cancellation**: transitions to `CANCEL_REQUESTED`; the worker checks cancellation cooperatively before each pipeline stage and confirms `CANCELLED`.
- **Retry**: allowed only for `FAILED` jobs with `retryCount < maxRetries` (default `3`) and non-permanent failure categories (`INVALID_REQUEST` cannot be retried). Creates a new `QUEUED` job linked via `parentJobId`, preserving original job history and revalidating snapshot ownership.

## Milestone 4 Reliability & Remaining Limitations

- Requesting `GET /api/v1/analysis/jobs/{jobId}/result` before `COMPLETED` or cancelling a terminal job throws `IllegalStateException`, mapped to `409 CONFLICT` (`ErrorEnvelope`) on `/api/v1/*`.
- Cancellation requested mid-execution transitions to `CANCEL_REQUESTED`; the worker confirms `CANCELLED` cooperatively without persisting a completed `analysisId`.
- **Remaining limitation**: Job submission does not enforce an application-level idempotency key for identical concurrent `POST /api/v1/analysis/jobs` requests (each submission creates a distinct `jobId`).

## Restart & Stale-Job Recovery

- `QUEUED` jobs reside in PostgreSQL and survive application restarts.
- `AnalysisJobWorker.pollOnce()` periodically invokes `AnalysisJobService.recoverStaleJobs(Duration)`:
  - `CANCEL_REQUESTED` with expired heartbeat → confirmed `CANCELLED`.
  - `RUNNING` with expired heartbeat and remaining retries → re-queued (`QUEUED`) with incremented `retryCount`.
  - `RUNNING` with expired heartbeat and exhausted retries → marked `FAILED` (`WORKER_INTERRUPTED`).

## API Endpoints (`/api/v1/analysis/jobs`)

All endpoints require authentication and enforce `owner_user_id` isolation (returning `404` for other users' jobs).

| Method | Path | Response |
|---|---|---|
| `POST` | `/api/v1/analysis/jobs` | `202 Accepted` — `ApiEnvelope<AnalysisJobResponse>` |
| `GET` | `/api/v1/analysis/jobs?page=0&size=20` | `200 OK` — `ApiEnvelope<AnalysisJobPageResponse>` |
| `GET` | `/api/v1/analysis/jobs/{jobId}` | `200 OK` — `ApiEnvelope<AnalysisJobResponse>` |
| `GET` | `/api/v1/analysis/jobs/{jobId}/result` | `200 OK` — `ApiEnvelope<AnalysisResponse>` (completed jobs only) |
| `POST` | `/api/v1/analysis/jobs/{jobId}/cancel` | `200 OK` — `ApiEnvelope<AnalysisJobResponse>` |
| `POST` | `/api/v1/analysis/jobs/{jobId}/retry` | `202 Accepted` — `ApiEnvelope<AnalysisJobResponse>` |

## Security

- Repository URLs and error messages are sanitized before persisting into `analysis_jobs`.
- Never stores credentials or access tokens in job records or logs.
- Every read, result fetch, cancel, and retry operation scopes strictly to the authenticated user.

## Testing

- Unit tests: `AnalysisJobServiceTest` runs in the default suite (`./mvnw.cmd test`).
- PostgreSQL integration tests (`V1`–`V10` migration & live pessimistic locking) require a running PostgreSQL instance (`./mvnw.cmd test -Dgroups=integration -DexcludedGroups=network,docker`).
