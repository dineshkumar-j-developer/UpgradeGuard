# UpgradeGuard - Development Roadmap

**Project:** UpgradeGuard  
**Scope:** Java + Maven MVP  
**Shared context and sources:** See `00_START_HERE.md` and `11_RESEARCH_REFERENCES.md`.

# Document 6 - Development Roadmap (8 weeks)

## 6.1 Execution strategy

Build vertical slices. Every week must end with a working demonstration, tests and a small retrospective. Do not spend the first two weeks creating a perfect dashboard or writing all possible documentation.

Suggested time allocation if working alongside college: 2-3 focused hours on weekdays and one longer weekend block. If the available time is less, cut optional features rather than rushing the analysis engine.

## 6.2 Week-by-week roadmap

### Week 1 - Validate technical choices and establish the skeleton

**Goal:** Prove the central technical path on a tiny controlled fixture before building product infrastructure.

**Tasks**

- Create GitHub repository, README, issue board and branch strategy.
- Create Spring Boot backend and React/TypeScript frontend skeleton.
- Start PostgreSQL using Docker Compose; configure Flyway.
- Create one Java Maven fixture library v1 and v2 where v2 removes/changes a public method.
- Create one consumer Maven project that calls the affected method.
- Test Revapi against the two artifact versions and inspect output format.
- Test JavaParser + Symbol Solver against the consumer project.
- Compare Maven Dependency Plugin tree output with the expected dependency graph.
- Record supported versions and unsupported cases.

**Deliverable/demo**

- A command-line proof that identifies an API change and locates a consumer usage in a known fixture.

**Exit criteria**

- API diff adapter choice is proven on at least three fixture changes.
- Source resolution is successful on the first supported fixture.
- If either tool cannot provide the required evidence, revise the approach before adding UI.

### Week 2 - Domain model, database and repository ingestion

**Goal:** Save an immutable repository snapshot and analysis request.

**Tasks**

- Add user, repository, installation, analysis job and audit entities.
- Add Flyway schema and repository access rules.
- Implement GitHub repository registration/import.
- Fetch and pin source to a commit SHA.
- Detect `pom.xml`, source roots and unsupported multi-module structures.
- Add REST endpoints for repositories and analysis creation.
- Add integration tests using a local GitHub API stub or public test repository.

**Deliverable/demo**

- Sign in/import a repository, choose a commit and submit an analysis request; job appears as `QUEUED`.

**Exit criteria**

- Cross-user repository access is denied.
- Job stores full commit SHA and unique idempotency key.

### Week 3 - Maven dependency graph and snapshots

**Goal:** Reliably resolve and compare baseline/candidate dependency graphs.

**Tasks**

- Implement Maven project model extraction and configuration validation.
- Implement dependency resolver adapter.
- Build baseline and candidate graph snapshots using the user-selected version override.
- Normalize coordinates, scopes, direct/transitive flags and paths.
- Detect added/removed/version-changed nodes.
- Add tests for dependency management, transitive dependencies, exclusions and scopes on supported fixtures.
- Add clear errors for profiles/extensions/multi-module cases not supported.

**Deliverable/demo**

- Select an artifact upgrade and display the baseline/candidate dependency graph diff.

**Exit criteria**

- Dependency graph matches the Maven reference output for all controlled supported fixtures.

### Week 4 - API compatibility analysis

**Goal:** Normalize API-change results from Revapi (or selected adapter).

**Tasks**

- Implement `ApiCompatibilityAnalyzer` interface and Revapi adapter.
- Fetch old/new artifact versions and required metadata.
- Normalize changed type/method/field/constructor details.
- Store API change findings and raw evidence.
- Add unit/integration fixtures for removed type, removed method, changed parameter/return signature, visibility change and added method.
- Evaluate japicmp as fallback if Revapi integration is too costly.

**Deliverable/demo**

- The API changes view displays normalized changes between two artifact versions.

**Exit criteria**

- Supported API changes in fixture suite are consistently detected and raw evidence is accessible.

### Week 5 - Source usage mapping and explainable classification

**Goal:** Link API changes to actual source locations.

**Tasks**

- Configure JavaParser language level from Maven compiler settings.
- Configure symbol solver using source roots and resolved classpath.
- Find method/type/constructor/field usages for supported change types.
- Persist resolved and unresolved source usage candidates.
- Implement deterministic finding classification.
- Add coverage counters (files parsed, files skipped, symbols resolved/unresolved).
- Write negative tests for similarly named methods and unrelated types.

**Deliverable/demo**

- Report shows changed API, exact file/line usages and evidence class.

**Exit criteria**

- Fixture precision/recall can be calculated; ambiguous matches are not promoted to confirmed findings.

### Week 6 - Worker orchestration, optional validation and security controls

**Goal:** Run analysis asynchronously and safely for controlled demo repositories.

**Tasks**

- Implement DB-backed job claiming, lease, heartbeat, retries and recovery.
- Run worker as a separate process/profile.
- Add optional validation runner for approved fixture repositories.
- Enforce timeout, CPU/memory/PID limits, non-root, no privileged mode, no-new-privileges, dropped capabilities and temporary workspace.
- Ensure web/API process does not mount Docker socket.
- Add validation statuses, bounded logs and correlation IDs.
- Add tests for timeout, worker restart and repeated job submission.

**Deliverable/demo**

- Submit an analysis, close/restart worker, observe recovery; run a controlled compile/test validation and view the exit status.

**Exit criteria**

- A worker restart does not permanently strand a job; validation is opt-in and resource-bounded.

### Week 7 - Frontend experience and GitHub integration polish

**Goal:** Deliver a clear report that makes the differentiator obvious.

**Tasks**

- Build repository list and repository detail screens.
- Build dependency selection and target-version analysis form.
- Build job progress/status screen.
- Build report summary, API changes, source usages and graph changes sections.
- Add filters for evidence category and validation status.
- Add empty/loading/error/partial states.
- Add Markdown export if core flows are stable.
- Add basic webhook validation only if the core app is already stable; otherwise defer it.

**Deliverable/demo**

- A user can import a repository, run an analysis and inspect evidence through the UI.

**Exit criteria**

- Full happy-path demo works without direct database edits or manual CLI intervention.

### Week 8 - Evaluation, polish, deployment and interview readiness

**Goal:** Demonstrate correctness and communicate limitations honestly.

**Tasks**

- Build a golden benchmark of 12-20 controlled upgrade cases.
- Include true-positive, no-impact, transitive-change, unresolved-source and validation-failure cases.
- Measure precision/recall for supported usage mapping, graph correctness, analysis time and repeatability.
- Compare UpgradeGuard workflow with baseline tool outputs (Renovate/Dependabot + Revapi + Maven tests + manual mapping).
- Fix the highest-impact false positives.
- Add screenshots, architecture diagram, test instructions and demo script.
- Deploy API/UI; keep untrusted build execution disabled in public demo unless a secure runner is configured.
- Write resume bullets only from measured results.

**Deliverable/demo**

- Reproducible end-to-end demo, test report, architecture explanation and honest limitation list.

**Exit criteria**

- Every reported metric is backed by a test run and a reproducible fixture.
- No claim of complete or guaranteed breakage detection.

## 6.3 Critical path

```mermaid
flowchart TD
    A[Fixture design + tool spike] --> B[Repository snapshot]
    B --> C[Maven baseline/candidate graphs]
    C --> D[API compatibility diff]
    D --> E[Source usage mapping]
    E --> F[Evidence classification + report model]
    F --> G[Async job worker + optional validation]
    G --> H[React report UI]
    H --> I[Benchmark + deployment]
```

The highest-risk work is the Revapi/japicmp integration and source symbol resolution. Prototype these before spending significant time on UI.

## 6.4 Scope cuts if time is short

If only 6 weeks are available:

1. Drop webhook handling and GitHub Check Runs.
2. Use public repositories or a manually supplied repository URL for the demo; keep GitHub App install flow minimal.
3. Keep candidate build/test validation local and opt-in, or mark it `NOT_RUN` in the public deployment.
4. Support a single-module POM only.
5. Skip PDF/export polish; deliver an HTML report and Markdown export.
6. Do not add AI-generated recommendations.

Do **not** cut fixture testing, API-to-usage evidence, or truthful analysis coverage. Those are the project's core value.

---
