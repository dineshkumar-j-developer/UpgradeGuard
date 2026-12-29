# ADR-003: PostgreSQL-Based Persistent Job Queue

- **Status:** Accepted (Baseline from `UG-DOC-02` & `UG-DOC-04`, pending team sign-off)
- **Date:** 2026-12-28 (Revised in Phase 2 Review)
- **Owner:** Member 1 (Backend) & Member 3 (Infrastructure)

## Context
Maven dependency resolution, upgrade comparison, API compatibility analysis, and report generation are long-running operations. Furthermore, `analysis_runs` (`V6`) references `analysis_jobs` (`V5`) via a foreign key.

## Problem
How should UpgradeGuard enqueue, claim, track, retry, cancel, and recover asynchronous analysis jobs durably across service restarts, and when should the `V5` schema be introduced?

## Options Considered
1. **PostgreSQL Durable Queue (`analysis_jobs` + `SELECT ... FOR UPDATE SKIP LOCKED` + Leases/Heartbeats)**
   - Introduce `V5` (`analysis_jobs`, `analysis_job_events`) schema in **Week 3** alongside `V6` (`analysis_runs`) and `V7` (`dependency_snapshots`) so foreign keys are valid from the start, while implementing full worker polling, leases, heartbeats, retries, and recovery in **Week 6** (`UG-032`, `UG-033`).
2. **External Message Broker (RabbitMQ / Redis / Kafka)**
   - Adds operational overhead, cost, and dual-write consistency issues.
3. **In-Memory `@Async` Executor**
   - Loses jobs on restart; unacceptable for production.

## Recommended Decision
Adopt **Option 1 (PostgreSQL-Based Persistent Job Queue)** with **Week 3 `V5` schema creation** and **Week 6 worker orchestration**:
- **States:** `QUEUED`, `RUNNING`, `RETRY_WAIT`, `CANCEL_REQUESTED`, `SUCCEEDED`, `FAILED`, `CANCELLED`.
- **Atomic Claiming:** `SELECT ... FROM analysis_jobs WHERE status IN ('QUEUED', 'RETRY_WAIT') AND available_at <= now() ORDER BY available_at ASC LIMIT 1 FOR UPDATE SKIP LOCKED`.
- **Leases & Recovery:** Claiming sets `lease_owner`, `lease_expires_at`, and `heartbeat_at`. A background reaper resets expired leases to `RETRY_WAIT` (or `FAILED` if `attempt_count >= max_attempts`).
- **Idempotency:** Unique `(requested_by_user_id, idempotency_key)` constraint prevents duplicate job creation.

## Advantages and Disadvantages
- **Advantages:** Clean `V5 -> V6 -> V7` foreign-key ordering without placeholder hacks; transactional consistency; survives restarts.
- **Disadvantages:** Polling introduces ~1–2s pickup latency (acceptable for multi-second Maven analyses).

## Security Implications
- `analysis_job_events.safe_message` and `analysis_jobs.error_code` must be sanitized—never store tokens, raw stack traces, or private repo secrets.
- Per-user and per-repository concurrency quotas prevent queue starvation.

## Implementation Impact
- `UG-016` (Week 3) applies `V5`, `V6`, and `V7` migrations together so `analysis_runs.job_id -> analysis_jobs.id` is valid.
- `UG-032` and `UG-033` (Week 6) implement the job lifecycle APIs, worker poller, leases, heartbeats, retries, and recovery.
