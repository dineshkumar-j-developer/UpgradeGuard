# UpgradeGuard Backend

**Profile-Aware Dependency Upgrade Risk Analysis and Coverage-Preserving Build-Context Reduction**

Java 21 · Spring Boot · PostgreSQL · Flyway (`V1`–`V10`) · Eclipse Aether · JavaParser · Apache PDFBox · Docker

## Capabilities

- **Maven Analysis**: POM discovery, profile activation, parent/BOM effective model resolution, JDK/OS/property build-context generation, and deterministic dependency graph resolution.
- **Upgrade & Impact Analysis**: Safe POM version simulation, before/after graph comparison, SHA-256 impact signatures, coverage-preserving context reduction, and evidence-based risk assessment.
- **Source-Code & API Compatibility** ([docs/SOURCE_AND_API_ANALYSIS.md](docs/SOURCE_AND_API_ANALYSIS.md)): JavaParser AST extraction, pure-JDK JVMS §4 JAR bytecode metadata reader, structural compatibility classification, and automatic online/offline Maven artifact resolution.
- **Persistence & Ownership** ([docs/ANALYSIS_PERSISTENCE.md](docs/ANALYSIS_PERSISTENCE.md)): PostgreSQL + Flyway `V1`–`V10`, analysis-to-snapshot linking (`snapshot_id`, `upgraded_snapshot_id`), transactional `GRAPH_CHANGE`/`API_COMPATIBILITY`/`SOURCE_USAGE` finding persistence with SHA-256 deduplication, and strict owner-scoped APIs.
- **Background Analysis Jobs** ([docs/BACKGROUND_ANALYSIS_JOBS.md](docs/BACKGROUND_ANALYSIS_JOBS.md)): Durable DB-backed job queue (`analysis_jobs`), pessimistic-lock claiming, bounded worker pool, cooperative cancellation with active Docker container termination, retry lineage, and stale-job recovery.
- **Docker Validation Security** ([docs/DOCKER_VALIDATION_SECURITY.md](docs/DOCKER_VALIDATION_SECURITY.md)): Non-root, read-only rootfs, dropped caps, `--no-new-privileges`, `--ipc=none`, `--memory-swap` pinned, bounded 256 KiB logs, secret scrubbing, and path-traversal/symlink rejection.
- **PDF Reports** ([docs/PDF_ANALYSIS_REPORTS.md](docs/PDF_ANALYSIS_REPORTS.md)): Multi-page A4 reports generated on demand via Apache PDFBox with cover banner, TOC, all 8 analysis sections, credential redaction, and safe download filenames.

## Quick Start

```powershell
# 1. Copy environment template and set real secrets
Copy-Item .env.example .env

# 2. Start PostgreSQL
docker compose up -d db

# 3. Run default unit & controller test suite
.\mvnw.cmd test

# 4. Run PostgreSQL integration tests
.\mvnw.cmd test "-Dgroups=integration" "-Dsurefire.excludedGroups=network,docker"

# 5. Start API server
.\mvnw.cmd spring-boot:run
```

See [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) and [docs/PRODUCTION_READINESS.md](docs/PRODUCTION_READINESS.md) for deployment and verification details.
