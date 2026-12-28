# Dependency Context & Graph REST API

This document describes the REST endpoints exposing UpgradeGuard Part 1 (profile discovery, build-context generation, and context-specific transitive dependency graph resolution) for consumption by Part 2 and downstream services.

Base path: `/api/dependencies`

No OpenAPI/Swagger dependency is currently configured in `pom.xml`.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/dependencies/discover?repositoryUrl=...` | Existing endpoint — detect build files |
| `GET` | `/api/dependencies/discover/contents?repositoryUrl=...` | Existing endpoint — fetch build file contents |
| `GET` | `/api/dependencies/parse?repositoryUrl=...` | Existing endpoint — parse dependencies (unchanged) |
| `GET` | `/api/dependencies/profiles?repositoryUrl=...` | Existing endpoint — discover Maven profiles (reused) |
| `POST` | `/api/dependencies/contexts` | Generate supported Maven build contexts |
| `POST` | `/api/dependencies/graphs` | Resolve context-specific per-module dependency graphs |

## Input Rules (Shared by `POST /contexts` and `POST /graphs`)

Either `repositoryUrl` **or** a non-empty `buildFiles` list is required:

- `repositoryUrl` (optional string, max 2048 chars): GitHub repository URL. Used to fetch snapshot metadata (`commitSha`) and Maven POM files via `DependencyDiscoveryService`.
- `buildFiles` (optional array): Direct Maven POM inputs (`{ "filePath": "pom.xml", "content": "<project>...</project>" }`). Only safe relative `pom.xml` paths are accepted (no absolute paths or `..` traversal).
- `jdkVersions` (optional array of strings): Explicit target JDK versions. When omitted along with other targeting fields, `MavenBuildContextGenerator` synthesizes contexts from discovered profiles.
- `operatingSystems` (optional array): `{ "name", "family", "arch", "version" }`.
- `userProperties` (optional map): Target Maven `-Dkey=value` properties.
- `explicitlyActiveProfiles` / `explicitlyInactiveProfiles` (optional sets of strings): Equivalent to `-P` / `-P!`.
- `projectDirectory` (optional string, max 1024 chars): Base directory for file-based profile activation.
- `maxContexts` (optional int, `1..32`, default `32`): Maximum generated contexts; exceeding the limit sets `truncated = true` and emits a `WARNING` diagnostic.

Additional fields on `POST /api/dependencies/graphs`:
- `offline` (optional boolean): Defaults to `true` when `localRepositoryPath` is provided, `false` otherwise.
- `localRepositoryPath` (optional string, max 1024 chars): Local Maven repository directory. Must exist and be a directory when supplied.

## `POST /api/dependencies/contexts`

### Request Example
```json
{
  "buildFiles": [
    {
      "filePath": "pom.xml",
      "content": "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">...</project>"
    }
  ],
  "jdkVersions": ["17", "21"],
  "operatingSystems": [{ "family": "unix" }],
  "userProperties": { "env": "prod" },
  "explicitlyActiveProfiles": ["ci"],
  "explicitlyInactiveProfiles": ["default-prof"],
  "maxContexts": 16
}
```

### Response Example
```json
{
  "project": {
    "repositoryUrl": null,
    "commitSha": null
  },
  "discoveredProfiles": [],
  "contexts": [
    {
      "contextId": "ctx-1",
      "jdkVersion": "17",
      "operatingSystem": { "name": "Linux", "family": "unix", "arch": null, "version": null },
      "userProperties": { "env": "prod" },
      "systemProperties": {},
      "activeProfiles": ["ci", "jdk17", "prod"],
      "inactiveProfiles": ["default-prof"],
      "rationale": "explicit-target"
    }
  ],
  "maxContextsLimit": 16,
  "truncated": false,
  "diagnostics": []
}
```

## `POST /api/dependencies/graphs`

### Response Example
```json
{
  "project": {
    "repositoryUrl": null,
    "commitSha": null
  },
  "summary": {
    "totalContexts": 1,
    "totalModules": 2,
    "completeGraphs": 1,
    "partialGraphs": 1,
    "failedGraphs": 0
  },
  "maxContextsLimit": 32,
  "truncated": false,
  "contexts": [
    {
      "contextId": "ctx-1",
      "jdkVersion": "21",
      "operatingSystem": null,
      "userProperties": {},
      "activeProfiles": [],
      "inactiveProfiles": [],
      "complete": false,
      "resolutionStatus": "PARTIAL",
      "moduleGraphs": [
        {
          "module": "com.test:app:1.0",
          "sourceFile": "pom.xml",
          "complete": false,
          "resolutionStatus": "PARTIAL",
          "nodes": [],
          "edges": [],
          "versionConflicts": [],
          "unresolvedArtifacts": [
            {
              "coordinates": "com.test:missing-lib:jar:9.9",
              "requestedBy": "com.test:app:1.0",
              "reason": "Artifact descriptor missing..."
            }
          ],
          "diagnostics": []
        }
      ],
      "diagnostics": []
    }
  ],
  "diagnostics": []
}
```

## Completeness & Resolution Status Semantics

Each module graph and context graph reports both `complete` (boolean) and `resolutionStatus`:
- `COMPLETE`: `complete == true` (no unresolved artifacts and no `ERROR` diagnostics).
- `PARTIAL`: `complete == false`, but at least one dependency node (or module graph) resolved successfully.
- `FAILED`: `complete == false` and no dependency node resolved successfully.

## Nullable / Unavailable Fields

- `project.repositoryUrl` / `project.commitSha` are `null` when `buildFiles` are submitted directly without a `repositoryUrl`.
- `operatingSystem` is `null` when no OS attributes were set on the context.
- `nodes[].managedByVersion` is `null` unless Maven Resolver reports `NODE_DATA_PREMANAGED_VERSION`.
- `versionConflicts[]` reports mediation decisions (`NEAREST_DEFINITION`, `FIRST_DECLARATION`, `DEPENDENCY_MANAGEMENT`) and does **not** imply incompatibility.

## Error Responses

Errors follow Spring's RFC 7807 `ProblemDetail` format:
- `400 Bad Request` — Validation errors (`MethodArgumentNotValidException`), malformed JSON, missing `repositoryUrl` and `buildFiles`, invalid `maxContexts`, path traversal in `filePath`, or non-existent `localRepositoryPath`.
- `502 Bad Gateway` — Infrastructure or I/O failure (`IOException`).

Credentials embedded in URLs (`https://user:pass@host`) and `Bearer <token>` headers are redacted from error messages, unresolved artifact reasons, and diagnostics.

## Consuming from Part 2

For each context in `contexts[]`, iterate `moduleGraphs[]` separately (modules are never merged). Identify dependencies by `groupId:artifactId:extension[:classifier]` (`versionlessKey`) and compare `version`, `scope`, `depth` (`1` = direct, `> 1` = transitive), `paths`, and `versionConflicts` while respecting `complete` and `unresolvedArtifacts`.
