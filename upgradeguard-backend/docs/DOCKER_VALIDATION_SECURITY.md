# Docker Validation Security, Isolation & Resource Control

This document summarizes the threat model, container hardening controls, network/filesystem isolation, resource limits, cancellation integration, and known limitations for UpgradeGuard's Docker-based Maven validation.

## Threat Model

Untrusted Maven projects may contain malicious plugins, scripts, build properties, symlinks, path-traversal entries, resource-exhaustion loops, or oversized logs. UpgradeGuard's validation runner isolates execution inside a restricted container and never executes untrusted Maven builds directly on the host.

> **Security Gate (`upgradeguard.validation.enabled`):** Live Docker validation remains disabled by default in `application.yml` (`false`) until deployment sandbox verification is complete.

## Container Hardening Controls (`DockerValidationCommandBuilder`)

- Non-root execution: `--user 65534:65534` (nobody).
- Dropped Linux capabilities: `--cap-drop=ALL`.
- Privilege escalation disabled: `--security-opt=no-new-privileges`.
- Read-only root filesystem: `--read-only`.
- Restricted writable temp directory: `--tmpfs /tmp:rw,noexec,nosuid,size=256m`.
- IPC isolation: `--ipc=none`.
- Ulimits: `--ulimit core=0:0 --ulimit nofile=1024:1024 --ulimit nproc=<pidsLimit>:<pidsLimit>`.
- Optional deployment-configured hardening: `--security-opt=seccomp=<path>` (`src/main/resources/security/docker-seccomp-maven.json` baseline provided), `--security-opt=apparmor=<profile>`, and `--runtime=<runtime>` (e.g., `runsc` for gVisor).
- No privileged mode (`--privileged` never emitted).
- No Docker/Podman/containerd/CRI-O socket mounts (`ManagedRepositoryPathResolver` and `validateSafeMountPath` reject `docker.sock`, `podman.sock`, `containerd.sock`, `crio.sock`, `/`, `/etc`, `/proc`, `/sys`, `/root`, `/var/run`, `/dev`, `/run`).
- No host networking (`--network=host` never emitted).
- No arbitrary user-controlled host paths in `ValidationRequest`: replaced with opaque `managedRepositoryId` resolved via canonical `toRealPath()` containment inside `upgradeguard.validation.managed-repositories-root` with symlink rejection (UG-SEC-002).
- Managed orphan-tracking label: `--label com.upgradeguard.managed=true`.
- Ephemeral containers: `--rm` plus explicit `docker rm -f` on timeout, cancellation, or startup failure.

## Resource Limits

Configured via `ValidationResourceLimits`:
- CPU limit: `--cpus=<cpus>` (default `2.0`).
- Memory limit with swap pinned: `--memory=<memory> --memory-swap=<memory>` (default `1g`).
- PID limit: `--pids-limit=<pids>` (default `256`, bounded `32..4096`).
- Execution timeout: enforced by `ProcessDockerCommandExecutor` (default `300s`, bounded `5..1800s`).
- Bounded log capture: capped at `256 KiB` with an explicit truncation notice.

## Network Isolation Strategy

- **Offline mode (`allowNetwork = false`, secure default)**: `--network=none` and Maven `-o`. Zero outbound network access.
- **Online mode (`allowNetwork = true`)**: Unrestricted `--network=bridge` is **rejected** by `EgressPolicyValidator`. Online mode requires `upgradeguard.validation.allow-online=true` and a dedicated isolated egress network (`upgradeguard.validation.egress-network`) with optional `upgradeguard.validation.egress-proxy-url` and explicit host allowlist (`upgradeguard.validation.egress-allowed-hosts`).
- **SSRF / Egress destination validation**: `EgressPolicyValidator` blocks loopback, RFC1918 private ranges, CGNAT (`100.64.0.0/10`), link-local, cloud metadata (`169.254.169.254`, `fd00:ec2::254`, `metadata.google.internal`), multicast, unspecified, IPv4-mapped IPv6, and alternate numeric/octal/hex IP encodings. All resolved DNS records are checked to mitigate DNS rebinding.
- **Infrastructure requirement**: Host-level firewall / egress proxy / Kubernetes `NetworkPolicy` enforcement is still required at deployment time for container-originated traffic.

## Filesystem & Input Safety

- Staged snapshots are mounted read-only at `/snapshot:ro`; builds write only to an isolated temporary `/workspace:rw` directory that is deleted in `finally`.
- `stageFiles(...)` rejects null bytes, absolute paths, `..` traversal, paths escaping the temp directory, and symbolic links.
- Optional local Maven repository mounts are read-only (`/m2repo:ro`).

## Command & Environment Safety

- `ProcessBuilder` receives an explicit argument list (no host shell string interpolation).
- Container names, profiles, resource limits, and Maven user properties are validated against strict regex allowlists.
- `ProcessDockerCommandExecutor.scrubEnvironment(...)` strips backend secrets (`DB_PASSWORD`, `JWT_SIGNING_SECRET`, `GITHUB_TOKEN`, etc.) from the Docker CLI environment, retaining only minimal execution variables.
- Command summaries, logs, and error messages are passed through `DependencyContextGraphApiService.sanitize(...)`.

## Cancellation & Cleanup

- `DockerMavenValidationRunner` invokes `onContainerStarted` / `onContainerFinished` callbacks so `AnalysisJobService` tracks the active container name per job ID.
- When the owning user cancels a `RUNNING` job, `AnalysisJobService.requestCancellation(...)` marks `CANCEL_REQUESTED` and triggers `docker rm -f` on that job's active container.
- A user can never cancel another user's job or container (`owner_user_id` check).

## Known Limitations

- **Live Docker runtime probe (Phase 8)**: Verified directly against Docker Desktop `29.5.3` using `--user 65534:65534 --cap-drop=ALL --security-opt=no-new-privileges --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m --ipc=none --cpus=1.0 --memory=256m --memory-swap=256m --pids-limit=64 --network=none`, confirming `uid=65534(nobody)`, `Read-only file system` on `/`, and writable `/tmp`.
- Seccomp custom JSON profiles, rootless Docker / gVisor / Firecracker runtime sandboxing, and online-mode egress firewalling (blocking RFC1918 ranges, loopback, link-local, and `169.254.169.254`) are deployment-level controls outside the backend codebase.
- Base images use pinned version tags (`maven:3.9.9-eclipse-temurin-{11,17,21}`) rather than immutable SHA-256 digests.
