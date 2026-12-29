# ADR-006: Secure Docker Worker Isolation

- **Status:** Proposed (Requires Team & Security Approval; Feature Disabled by Default)
- **Date:** 2026-12-28
- **Owner:** Member 3 (Infrastructure & Security), reviewed by Member 1 (Backend)

## Context
Optional build validation (`mvn validate` / `compile` / `test` / `verify`) executes repository-controlled POMs, Maven plugins, annotation processors, and test code. All repository inputs are untrusted.

## Problem
How can UpgradeGuard support optional build validation without exposing the API host, worker host, database, or secrets to arbitrary code execution?

## Options Considered
1. **Disposable Rootless/Hardened Container Sandbox per Validation Execution (`UG-038`)**
   - Worker invokes a strictly isolated container with `--user` non-root, `--cap-drop=ALL`, `--security-opt=no-new-privileges`, `--read-only` rootfs, ephemeral workspace tmpfs/volume, CPU/memory/PID/disk/time limits, and default `--network=none` (or controlled Maven proxy egress blocking loopback/private/link-local/metadata IPs).
2. **Execute `mvn` Directly on the Worker Host**
   - Unacceptable security risk; compromises host, DB credentials, and other users' data.
3. **Permanent Exclusion of Build Validation from MVP**
   - Safe, and remains the fallback if `UG-038` / `UG-041` threat tests cannot be verified in the target deployment environment.

## Recommended Decision
Adopt **Option 1 (Disposable Hardened Container Sandbox)** as a **conditional/gated capability**:
- Build validation is **DISABLED by default** (`upgradeguard.validation.enabled=false`).
- Validation may only be enabled after `UG-038` and `UG-041` adversarial tests pass (non-root, no Docker socket mounted inside sandbox, no host secrets/env vars injected, zip-slip/symlink escape blocked, resource limits enforced, process tree killed on timeout/cancellation).
- When disabled or when Docker is unavailable, the system **must** return `NOT_REQUESTED`, `NOT_PERFORMED`, `SKIPPED`, or `BLOCKED`—never `PASSED` and never falling back to host execution.

## Advantages and Disadvantages
- **Advantages:** Clear security boundary; prevents host compromise; honest reporting when validation cannot run.
- **Disadvantages:** Requires Docker-capable runner environment (often unavailable on basic free-tier PaaS).

## Security Implications
- Non-negotiable release gate (`UG-DOC-05` Section 9): if isolation cannot be independently verified, build validation stays disabled in production.

## Implementation Impact
- Prototype `MavenValidationService` and `ProcessDockerCommandExecutor` provide a starting reference for `UG-038`.
- `validation_executions` table (`V9`) records `sandbox_image_digest`, `status`, `exit_code`, `timeout_flag`, and `sanitized_log_key`.
