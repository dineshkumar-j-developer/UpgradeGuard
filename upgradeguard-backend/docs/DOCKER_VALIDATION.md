# Docker-Based Isolated Maven Validation API

This document describes the isolated Docker Maven validation milestone exposed at `POST /api/validation/run`.

## Architecture

1. `ValidationController` (`POST /api/validation/run`) — accepts `ValidationRequest`.
2. `ValidationOrchestrationService` — reuses `ContextReductionService` and `MavenPomVersionUpdater` to obtain the untouched original snapshot, isolated upgraded snapshot, and representative build-context groups.
3. `DockerMavenValidationRunner` — stages each snapshot into its own temporary directory, runs `ORIGINAL` and `UPGRADED` independently via `ContainerCommandExecutor`, guarantees container force-removal on timeout/cancel/startup failure, and deletes temporary directories in `finally`.
4. `DockerValidationCommandBuilder` — builds hardened `docker run` commands pinned to official Maven/Temurin images (`maven:3.9.9-eclipse-temurin-{11,17,21}`).
5. `ValidationResultClassifier` — classifies container outcomes into explicit `ValidationResultStatus` values.
6. `ProcessDockerCommandExecutor` — real Docker CLI implementation with timeout enforcement, 256 KiB bounded log capture, and credential redaction.

## Security Boundaries

- **Non-root execution**: `--user 65534:65534`.
- **No privileged mode & dropped capabilities**: `--cap-drop=ALL`, `--security-opt=no-new-privileges`.
- **No Docker socket mount**: `/var/run/docker.sock` is never mounted.
- **No host networking**: `--network=none` (offline) or `--network=bridge` (controlled egress only).
- **Read-only snapshot mount**: `-v <snapshot>:/snapshot:ro`, copied into an isolated writable `-v <work>:/workspace:rw`.
- **Resource limits**: `--cpus`, `--memory`, `--pids-limit`, and wall-clock timeout enforcement.
- **No secrets exposed**: minimal `HOME=/tmp` environment; credentials redacted from logs, commands, and errors.
- **Input validation**: strict allow-lists reject shell metacharacters in container names, profile IDs, and Maven user properties.

## Validation Stages & Classifications

Stages (`ValidationStage`): `DEPENDENCY_RESOLUTION`, `COMPILE`, `TEST`, `PACKAGE`.

Statuses (`ValidationResultStatus`):
- `PASSED`
- `DEPENDENCY_RESOLUTION_FAILED`
- `COMPILATION_FAILED`
- `TEST_FAILED`
- `TIMED_OUT` (never treated as dependency incompatibility)
- `INFRASTRUCTURE_FAILED` (never treated as dependency incompatibility)
- `CANCELLED` (never treated as dependency incompatibility)

Pair outcomes: `PASSED`, `REGRESSION_DETECTED`, `PRE_EXISTING_FAILURE`, `INCONCLUSIVE`.

Every original build context ID is traced back to its representative result in `contextTraces[]`.

## Limitations

- Live Docker container integration tests require a running Docker daemon (not running in this environment); core logic is verified via deterministic unit and MockMvc tests using a mocked `ContainerCommandExecutor`.
- Risk scoring is reserved for the next milestone.
