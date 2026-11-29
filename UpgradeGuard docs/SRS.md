# UpgradeGuard - Software Requirements Specification

**Project:** UpgradeGuard  
**Scope:** Java + Maven MVP  
**Shared context and sources:** See `00_START_HERE.md` and `11_RESEARCH_REFERENCES.md`.

# Document 2 - Software Requirements Specification (SRS)

## 2.1 Purpose

This SRS defines observable behavior and measurable quality requirements for the UpgradeGuard MVP. It is the basis for implementation, test cases and acceptance review.

## 2.2 System boundary

**Inside UpgradeGuard:** web UI, API, authentication/session, repository registry, dependency analysis orchestration, API comparison adapter, Java source usage analyzer, report generation, persistence and optional validation runner.

**External systems:** GitHub, Maven repositories (e.g. Maven Central or configured repositories), Maven/Java toolchain, Revapi (or chosen compatibility adapter), PostgreSQL and Docker/isolated execution runtime.

## 2.3 Assumptions

- The initial supported repository is a single-module Maven project with a conventional `pom.xml` and Java source roots.
- The user explicitly chooses an artifact and target version; the platform does not choose updates automatically.
- The selected repository revision is immutable during an analysis because it is pinned to a commit SHA.
- Maven dependency resolution depends on configured repositories, Maven settings and active profiles; the MVP documents which configuration is supported.
- The API comparison adapter operates on released artifacts that can be retrieved by coordinates, or on explicitly provided local artifacts for controlled fixtures.
- The user authorizes repository access. Tokens are scoped to the minimum required permissions and are not stored in plaintext.
- Static analysis cannot reliably infer every reflective, dynamic or runtime use.

## 2.4 Constraints

- One initial language: Java.
- One initial build system: Maven.
- One initial source-control provider: GitHub.
- Java 21 for UpgradeGuard server runtime; target repository source compatibility is detected from Maven compiler settings and is limited to tested language levels.
- PostgreSQL is the system of record.
- The MVP is a single-developer project; avoid infrastructure that does not directly validate the differentiator.
- Do not execute arbitrary repository code in a public shared environment.

## 2.5 Functional requirements

Priority: **M** = Must, **S** = Should, **L** = Later.

**FR-001 (M)** - The system shall authenticate a user before showing private repositories or analysis history.

Acceptance: Unauthenticated API requests return 401; cross-user records are inaccessible.

**FR-002 (M)** - The system shall register a GitHub repository using its immutable repository ID and owner/name metadata.

Acceptance: Repository details are stored without trusting owner/name alone as identity.

**FR-003 (M)** - The system shall retrieve repository source at a specific commit SHA.

Acceptance: Stored analysis input contains the exact commit SHA; branch movement does not change the job.

**FR-004 (M)** - The system shall detect a supported Maven project and identify its `pom.xml`.

Acceptance: Valid single-module fixture accepted; non-Maven/unsupported layouts return explicit reason.

**FR-005 (M)** - The system shall discover direct and resolved transitive dependencies for the selected effective Maven configuration.

Acceptance: Output includes GAV, scope, direct/transitive flag and parent path where available.

**FR-006 (M)** - The system shall allow a user to select a dependency and enter a target version.

Acceptance: Invalid/missing coordinate or version is rejected with field-level validation.

**FR-007 (M)** - The system shall store a baseline dependency graph and a candidate graph as separate immutable snapshots.

Acceptance: Snapshots are linked to one analysis job and are not overwritten by a later run.

**FR-008 (M)** - The system shall compare the old and new versions of the selected artifact using an API compatibility adapter.

Acceptance: API change findings include old/new coordinates, element kind, change type and tool evidence.

**FR-009 (M)** - The system shall analyze supported Java source usages of changed API elements.

Acceptance: Matching usages contain repository-relative file path and line/column; unresolved elements are explicit.

**FR-010 (M)** - The system shall detect relevant candidate dependency graph changes and conflict/convergence warnings.

Acceptance: Added/removed/version-changed nodes and dependency paths are recorded; Enforcer or equivalent findings are labelled separately.

**FR-011 (M)** - The system shall assign evidence class and confidence to each finding.

Acceptance: Finding schema distinguishes confirmed, likely, warning and unknown; no opaque numeric probability is shown.

**FR-012 (S)** - The system shall optionally run a bounded candidate compile/test validation.

Acceptance: Run is opt-in, has a recorded toolchain/command/exit code and is marked unavailable if unsafe configuration is detected.

**FR-013 (M)** - The system shall create a report that summarizes impact findings, dependency graph differences, validation and analysis limitations.

Acceptance: Report contains links to detailed finding evidence and coverage warnings.

**FR-014 (M)** - The system shall expose job progress and terminal status.

Acceptance: UI can refresh/poll and distinguish queued, running, partial, succeeded, failed and cancelled.

**FR-015 (M)** - The system shall prevent duplicate jobs for the same user/repository/commit/dependency/target using an idempotency key.

Acceptance: Repeated submission with same key returns the original job or a documented conflict.

**FR-016 (M)** - The system shall record an audit event for repository installation/removal, analysis creation and validation execution.

Acceptance: Audit events are queryable by authorized administrator/user.

**FR-017 (S)** - The system shall accept GitHub webhook events only after signature verification and replay protection.

Acceptance: Invalid signature returns 401/403; duplicate delivery does not create duplicate work.

**FR-018 (S)** - The system shall support Markdown report export.

Acceptance: Export contains the same findings and evidence references as the UI.

**FR-019 (L)** - The system shall support multi-module Maven repositories.

Acceptance: Deferred; MVP shall detect and report unsupported reactor structures accurately.

**FR-020 (L)** - The system shall create or update GitHub Check Runs / PR comments.

Acceptance: Deferred until core result quality and permissions are validated.


## 2.6 Non-functional requirements

**NFR-001 - Security**

Requirement: All external requests use HTTPS in deployed environments.

Verification: Deployment test / TLS check.

**NFR-002 - Authorization**

Requirement: Every repository, job and report read must verify ownership or installation access.

Verification: Negative authorization tests.

**NFR-003 - Secret handling**

Requirement: GitHub tokens/private keys are not stored in plaintext or logged.

Verification: Secret scan and log tests.

**NFR-004 - Job isolation**

Requirement: Build/test execution is opt-in and runs outside the API process with resource limits.

Verification: Inspect runner configuration and test timeout/limits.

**NFR-005 - Availability**

Requirement: MVP target >= 99% availability during demo/test windows; no production SLA is claimed.

Verification: Basic health checks and uptime observation.

**NFR-006 - Performance**

Requirement: API metadata/list endpoints target P95 <= 500 ms under 10 concurrent users on demo hardware, excluding analysis endpoints.

Verification: Load test.

**NFR-007 - Analysis latency**

Requirement: Record stage timings; small fixtures target completion within 5 minutes. Large repositories may exceed this.

Verification: Stage metrics.

**NFR-008 - Reproducibility**

Requirement: Persist commit SHA, Maven/JDK/tool versions, target coordinate, profile selection and relevant options.

Verification: Re-run comparison.

**NFR-009 - Traceability**

Requirement: Every finding links to source/API/dependency evidence or carries an unresolved reason.

Verification: Report integrity tests.

**NFR-010 - Maintainability**

Requirement: Code is divided into domain modules with defined interfaces and automated tests.

Verification: Module architecture review.

**NFR-011 - Portability**

Requirement: Local development supported through Docker Compose for PostgreSQL and documented setup.

Verification: Fresh-machine setup exercise.

**NFR-012 - Observability**

Requirement: Every job has a correlation ID and stage-level structured logs.

Verification: Log inspection.

**NFR-013 - Data minimization**

Requirement: Store only repository metadata, analysis evidence and necessary report output; support deletion of repository/job data.

Verification: Deletion test.

**NFR-014 - Accessibility**

Requirement: Keyboard-accessible primary flows, semantic form controls, readable contrast and severity not conveyed by color alone.

Verification: Manual accessibility pass.


## 2.7 Data validation rules

- Maven coordinates must include `groupId` and `artifactId`; `version` must be a valid non-empty Maven version string.
- Baseline and target versions must differ.
- Repository URL must resolve to an authorized GitHub repository or a public repository explicitly permitted by the import flow.
- Commit SHA must be stored in full form returned by GitHub.
- A repository must be recognized as Maven before dependency-analysis job creation.
- Unsupported POM constructs (e.g. unresolved properties, unresolved parents, required custom extensions) must stop or downgrade the analysis with a visible reason.
- A target version unavailable from configured artifact repositories must produce `ARTIFACT_NOT_FOUND`, not an empty-success report.

## 2.8 Job state model

```text
QUEUED
  -> FETCHING_SOURCE
  -> DISCOVERING_MAVEN_MODEL
  -> RESOLVING_BASELINE
  -> RESOLVING_CANDIDATE
  -> API_COMPARISON
  -> SOURCE_USAGE_ANALYSIS
  -> GRAPH_COMPARISON
  -> VALIDATION_PENDING (optional)
  -> VALIDATING (optional)
  -> REPORTING
  -> SUCCEEDED | PARTIAL | FAILED | CANCELLED
```

`PARTIAL` means the system generated useful evidence but one or more stages could not complete. `FAILED` means no usable report could be generated. A validation failure is not necessarily an analysis failure; a report can be `SUCCEEDED` with validation `FAILED`.

## 2.9 Error model

| Error code | Meaning | User-facing action |
|---|---|---|
| REPOSITORY_NOT_FOUND | Repository deleted or inaccessible | Check repository selection/permissions. |
| REPOSITORY_PERMISSION_DENIED | GitHub installation lacks access | Reinstall app or grant repository access. |
| COMMIT_NOT_FOUND | Pinned revision unavailable | Refresh repository and select another revision. |
| NOT_MAVEN_PROJECT | No supported Maven POM found | Select a Maven repository. |
| UNSUPPORTED_MULTI_MODULE | MVP cannot fully analyze reactor | Use a single-module fixture or wait for later support. |
| MAVEN_MODEL_UNRESOLVED | Parent/property/profile could not resolve | Provide supported settings/profile or fix the POM. |
| DEPENDENCY_RESOLUTION_FAILED | Baseline/candidate graph could not resolve | Inspect repository connectivity and coordinates. |
| ARTIFACT_NOT_FOUND | Old/new artifact unavailable | Verify target version/repository. |
| API_DIFF_FAILED | Compatibility adapter failed | Show tool output and mark API stage incomplete. |
| SOURCE_RESOLUTION_PARTIAL | Some usages could not be bound to symbols | Show parsed but unresolved candidate locations. |
| VALIDATION_UNAVAILABLE | Safe execution not supported/configured | Static analysis report remains available. |
| VALIDATION_TIMEOUT | Candidate build exceeded time limit | Show timeout and partial logs. |
| RESOURCE_LIMIT_EXCEEDED | Worker exceeded CPU/memory/disk/PID limits | Retry with a smaller repository or adjusted policy. |
| INTERNAL_ERROR | Unexpected failure | Display correlation ID, not stack trace/secrets. |

## 2.10 Security requirements

- Use least-privilege GitHub App permissions; begin with repository metadata and contents read access. Add check-run/write permission only when implemented.
- Verify GitHub webhook signatures using the raw request body and configured secret; reject invalid signatures; handle delivery IDs idempotently.
- Do not store installation tokens long term. GitHub installation access tokens expire after one hour; request them when needed and scope them to the repository where possible. [R9]
- Never execute repository-controlled commands in the Spring Boot API process.
- Build/test execution must be opt-in, time-bounded and isolated; the API must not expose the Docker daemon socket.
- Do not use `--privileged`; run as non-root, drop capabilities, disable privilege escalation, enforce memory/CPU/PID/disk limits and use an ephemeral workspace. OWASP recommends unprivileged containers and dropping unnecessary capabilities; it also warns against privileged containers. [R10]
- Do not claim Docker containers are a complete security boundary against hostile multi-tenant workloads. Use disposable VMs or a hardened sandbox service before offering public arbitrary-code execution.
- Prevent path traversal when extracting archives; normalize and validate every path.
- Escape all repository-controlled text in the frontend; render Markdown safely.
- Keep audit logs free of OAuth tokens, private keys and full authorization headers.

---
