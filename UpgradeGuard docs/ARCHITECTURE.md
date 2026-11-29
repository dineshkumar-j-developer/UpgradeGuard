# UpgradeGuard - System Architecture

**Project:** UpgradeGuard  
**Scope:** Java + Maven MVP  
**Shared context and sources:** See `00_START_HERE.md` and `11_RESEARCH_REFERENCES.md`.

# Document 3 - System Architecture (HLD + key LLD)

## 3.1 Architecture decision summary

| Decision | Choice | Reason |
|---|---|---|
| Application style | Modular monolith | Strong module boundaries without distributed-system overhead. |
| Runtime | Java 21 + Spring Boot | Consistent Java stack for APIs, orchestration and domain logic. |
| Frontend | React + TypeScript + Vite | Typed UI and fast local feedback. |
| Database | PostgreSQL | Relational consistency for repositories/jobs/findings; JSONB for tool evidence where structure varies. |
| Job coordination | PostgreSQL-backed queue using row locking/leases | Avoid broker infrastructure for the initial workload. |
| Worker packaging | Same codebase, separate worker process/profile | Isolates long-running work from HTTP request threads and allows later extraction. |
| API diff | Revapi adapter first; japicmp evaluated as alternative | Reuse mature compatibility engines. Revapi supports Maven integration and embedded use. [R6] |
| Source analysis | JavaParser + Symbol Solver; evaluate compiler API/JDT if resolution limits block accuracy | AST identifies syntax; symbol solving resolves names/types where classpath/configuration permit. [R11] |
| Dependency graph | Maven Dependency Plugin or Maven Resolver adapter | Use Maven's resolution behavior rather than approximate POM traversal. [R7] |
| Validation | Optional isolated runner | A build/test is useful evidence, but source execution is a security boundary. |

## 3.2 System context (C4 Level 1)

```mermaid
flowchart LR
    Dev[Java Developer / Reviewer]
    UG[UpgradeGuard]
    GH[GitHub]
    MR[Maven Artifact Repositories]
    DB[(PostgreSQL)]
    Runner[Isolated Analysis Runner]
    Dev -->|Connect repo, request analysis, view evidence| UG
    UG <-->|Repository metadata and source access| GH
    UG -->|Resolve artifacts / retrieve metadata| MR
    UG <--> DB
    UG -->|Queue job / submit bounded task| Runner
    Runner -->|Stage results / logs| DB
```

## 3.3 Container view (C4 Level 2)

```mermaid
flowchart TB
    Browser[React + TypeScript Web UI]
    API[Spring Boot API process]
    Worker[Spring Boot Worker process]
    DB[(PostgreSQL)]
    GitHub[GitHub App / REST API]
    Maven[Maven repositories]
    Runner[Ephemeral analysis container / runner]

    Browser -->|HTTPS REST| API
    API --> DB
    API <-->|OAuth/App installation metadata| GitHub
    API -->|Create job| DB
    Worker -->|Claim job with lease| DB
    Worker --> GitHub
    Worker --> Maven
    Worker --> Runner
    Runner -->|Structured stage output| Worker
    Worker --> DB
```

The API process and worker process are two runtime roles from one codebase. This is not a microservice split: they share the domain model and database and are deployed as one product. The worker is separate so long analyses do not block REST requests.

## 3.4 Component/module boundaries

| Module | Responsibilities | Must not do |
|---|---|---|
| `identity` | User identity, session, authorization checks | Store raw GitHub tokens in ordinary entities/logs |
| `github` | App installation, repository metadata, source archive/checkout, webhook verification | Make product risk decisions |
| `repository` | Repository registry, supported project detection, commit pinning | Execute arbitrary repository scripts |
| `maven` | POM model, dependency resolution adapter, dependency coordinates/tree | Generate UI report text |
| `analysis` | Job orchestration, state transitions, stage retry, idempotency | Expose shell commands to users |
| `apicompat` | Adapter around Revapi/japicmp, normalize API diff items | Pretend all semantic changes are detectable |
| `sourceanalysis` | Parse source, resolve symbols, map API elements to usages | Claim reflection/runtime behavior is fully covered |
| `impact` | Compare graphs, join API changes to usage records, classify evidence | Output uncalibrated probability percentages |
| `validation` | Execute permitted Maven commands in isolated runner, capture results | Run builds inside web/API process |
| `reporting` | Persist report summary, finding grouping and export | Mutate original source repository |
| `audit` | Security and user-action events | Log secrets or full tokens |

## 3.5 Analysis pipeline

### Stage 0 - Normalize input

- Resolve GitHub repository ID, full commit SHA, selected Maven module/POM path, selected dependency coordinate, baseline version and target version.
- Persist toolchain settings and active Maven profiles.
- Create idempotent analysis job.

### Stage 1 - Fetch source

- Fetch a source archive or shallow checkout for the pinned commit.
- Validate repository path and archive members.
- Create a unique ephemeral workspace.
- Record source checksum/commit SHA.

### Stage 2 - Detect and model Maven project

- Parse the root `pom.xml` and supported parent/property/dependency-management elements.
- Detect modules, profiles, Maven wrapper and `.mvn/extensions.xml`.
- For MVP, support the documented single-module configuration; reject or mark unsupported when the POM requires unsupported build extensions or unresolved profiles.
- Do not infer the final graph by merely reading direct `<dependency>` declarations.

### Stage 3 - Resolve baseline and candidate dependency graphs

- Baseline graph uses the existing version.
- Candidate graph uses the selected target version (temporary copy/overlay, not an edit to the user's repository).
- Prefer Maven's resolver behavior through a pinned Maven Dependency Plugin or Maven Resolver implementation.
- Record direct/transitive flag, scope, version, parent path, exclusions and conflict/mediation evidence where exposed.
- The Maven Dependency Plugin provides `dependency:tree`, `dependency:resolve` and analysis goals; its tree goal reports the resolved hierarchy. [R7]
- The Enforcer convergence rule can detect cases where the same artifact is resolved at different versions along dependency paths; treat it as a separate graph finding. [R8]

### Stage 4 - Compare selected artifact APIs

- Retrieve old and target artifact binaries and associated metadata from configured artifact repositories.
- Run Revapi against the two versions through a controlled adapter.
- Normalize output to a stable internal `ApiChange` model: element kind, old/new signature, compatibility classification, tool severity, description and source artifact version.
- Prototype Revapi first. Verify machine-readable output and behavior on fixture changes before committing to it. Keep an adapter interface so japicmp can be evaluated without changing the report domain model.
- Do not reimplement class-file compatibility analysis in the MVP.

### Stage 5 - Map API changes to repository usages

- Parse supported Java source roots with JavaParser at the detected source language level.
- Build a type-solver configuration from project source roots and resolved dependency JARs.
- Attempt resolution of method calls, constructors, fields and type references to fully qualified declarations/signatures.
- Compare normalized resolved symbols with changed API elements.
- Store exact matches with file/line/column and resolution status.
- Store unresolved candidate matches separately; do not call them confirmed impacts.
- JavaParser creates an AST. Its Symbol Solver complements parsing by resolving the declaration to which a symbol refers; it is not a substitute for full compiler/runtime semantics. [R11]

### Stage 6 - Compare dependency graph impact

- Compare baseline and candidate graph nodes by Maven coordinate.
- Record added, removed and version-changed nodes.
- Retain all available dependency paths so a transitive artifact can be traced to a top-level dependency.
- Highlight convergence conflicts, version mediation changes and changed scopes.
- Do not automatically classify every graph change as a breaking change.

### Stage 7 - Optional validation

- Only run when user explicitly enables it and the repository passes the supported-runner policy.
- Use a clean, ephemeral workspace and a pinned JDK/Maven toolchain.
- Run a narrow default command: `mvn -B -ntp -DskipTests compile` first; if selected, run `mvn -B -ntp test` with a timeout. Never run arbitrary user-supplied shell text from an API field.
- Record exact command template, tool versions, exit code, elapsed time and bounded logs.
- Correlate compiler errors with known changed API signatures only where evidence supports the match.
- If the repository uses build extensions/custom plugins or unsupported settings, mark validation unavailable rather than bypassing safeguards.

### Stage 8 - Classify evidence and generate report

Use deterministic evidence categories, not a made-up statistical probability:

| Category | Example | Meaning |
|---|---|---|
| `CONFIRMED_BLOCKER` | Candidate compile failure matches removed/changed API used at a source location | Strongest evidence of an upgrade break in this run. |
| `HIGH_CONFIDENCE_USAGE` | Symbol solver resolves project call to a method that API diff marks incompatible | Exact static usage match; not proof of runtime failure. |
| `GRAPH_CONFLICT` | Candidate tree introduces conflicting/changed transitive version or convergence failure | Dependency-resolution concern requiring review. |
| `API_CHANGE_UNUSED_OR_UNRESOLVED` | Public API changed but no supported usage could be matched | Change exists; project impact is not established. |
| `WARNING` | Deprecated/modified API or potential semantic change | Review release notes/tests; not necessarily a break. |
| `UNKNOWN` | Resolver, parser or validation incomplete | Coverage limitation; must remain visible. |

Overall report status is one of:
- `BLOCKED`: at least one confirmed compile blocker.
- `REVIEW_REQUIRED`: high-confidence usage or graph conflict exists.
- `NO_SUPPORTED_IMPACT_FOUND`: no supported impact found, but this is explicitly **not a safety guarantee**.
- `INCOMPLETE`: one or more core stages could not complete.

## 3.6 Core domain interfaces (illustrative)

```java
public interface DependencyGraphResolver {
    ResolutionResult resolve(RepositorySnapshot repository,
                             MavenProjectConfig config,
                             DependencyOverride override);
}

public interface ApiCompatibilityAnalyzer {
    ApiDiffResult compare(ArtifactCoordinate baseline,
                          ArtifactCoordinate candidate,
                          AnalysisToolConfig config);
}

public interface SourceUsageAnalyzer {
    UsageAnalysisResult findUsages(SourceSnapshot source,
                                   List<ApiChange> changedApis,
                                   ResolvedClasspath classpath);
}

public interface ValidationRunner {
    ValidationResult validate(ValidationRequest request);
}
```

These interfaces separate product workflow from specific tools. The MVP should implement only the adapters needed for Java/Maven.

## 3.7 Core domain models

- `RepositoryRef`: GitHub repository ID, owner/name, default branch and installation reference.
- `RepositorySnapshot`: immutable commit SHA, POM path, source checksum and supported project configuration.
- `DependencyCoordinate`: group ID, artifact ID, version, type, classifier.
- `DependencyNode`: coordinate, scope, direct/transitive, optional flag, parent path and selected version.
- `AnalysisRequest`: repository snapshot, dependency coordinate, baseline/target versions, active profiles, validation options.
- `AnalysisJob`: state, timestamps, attempt, lease and failure code.
- `ApiChange`: changed type/member/signature and compatibility evidence.
- `SourceUsage`: file/line/column, resolved symbol, resolution confidence.
- `ValidationExecution`: command template, environment, status, exit code and bounded logs.
- `ImpactFinding`: evidence class, severity, references and explanation.
- `AnalysisReport`: summary status, counts, stage completeness and findings.

## 3.8 Asynchronous job processing

For the MVP, use a PostgreSQL job table as a durable queue:

1. API inserts `analysis_job` in `QUEUED` state.
2. Worker polls for eligible jobs.
3. Worker claims one job transactionally using `SELECT ... FOR UPDATE SKIP LOCKED` and writes `lease_owner`/`lease_expires_at`.
4. Worker records stage transitions in short transactions; it must not keep one database transaction open during a long build.
5. Worker heartbeat extends its lease.
6. A recovery routine requeues jobs whose lease expired, with an attempt limit.
7. Terminal state and report are committed atomically where practical.

Use bounded worker concurrency (start with 1-2 jobs). Add RabbitMQ only if independent worker scaling or queue throughput requires it and the MVP demonstrates a bottleneck.

## 3.9 Trust boundaries and validation execution

```mermaid
flowchart LR
    U[User / GitHub]
    API[Trusted API]
    DB[(PostgreSQL)]
    W[Trusted worker host]
    C[Ephemeral build container]
    M[Maven artifact mirror]
    U --> API
    API --> DB
    W --> DB
    W -->|read-only source + task| C
    C -->|approved artifact downloads only| M
    C -->|bounded result| W
```

**Security caveat:** a Docker container shares the host kernel and is not equivalent to a disposable virtual machine. For the student MVP, use controlled/public fixture repositories and explicitly enabled local validation. Never mount the Docker socket inside the build container, never use privileged mode, run as non-root, drop capabilities, set no-new-privileges, constrain CPU/memory/PIDs/time/disk, use ephemeral workspaces and restrict egress. OWASP's Docker guidance recommends non-root users, dropping capabilities and avoiding privileged containers. [R10]

Before accepting arbitrary private/untrusted repositories in a public hosted service, move execution to disposable VMs or a hardened sandbox runner. Keep static analysis available without executing project build scripts.

## 3.10 Failure handling and retry policy

- Retry transient GitHub 5xx, network errors and Maven repository rate failures with bounded exponential backoff.
- Do not retry deterministic errors such as invalid POM, missing artifact or unsupported project configuration without input changes.
- Each stage must be idempotent or persist enough state to avoid duplicating findings.
- Worker crashes must leave the job recoverable after lease expiration.
- Partial output must be preserved; a failed optional validation must not erase completed API/source analysis.
- Store truncated logs plus a pointer/checksum if external object storage is added later.

## 3.11 Deployment topology

**Local developer setup:**
- `frontend` dev server;
- Spring Boot API process;
- Spring Boot worker process (same backend artifact with worker profile);
- PostgreSQL through Docker Compose;
- local Docker engine for controlled validation only.

**Portfolio demo deployment:**
- React static build hosted on a static hosting provider;
- Spring Boot API and worker on a small VM/container host;
- managed PostgreSQL or Postgres container with persistent volume;
- worker validation disabled in public deployment unless a secure runner is configured.

## 3.12 Architecture evolution path

Extract only the execution worker first if there is a genuine need for independent compute scaling or stronger isolation. Keep domain modules in one codebase until independent deployment, team ownership or scaling pressure justifies service boundaries. Kafka and Kubernetes are not MVP requirements.

---
