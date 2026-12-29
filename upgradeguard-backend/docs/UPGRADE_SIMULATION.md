# Upgrade Simulation API

This document describes the isolated Maven dependency upgrade simulation milestone exposed at `POST /api/upgrades/simulate`.

> **Compatibility Disclaimer:** Upgrade simulation only updates POM declarations in an isolated working snapshot and resolves before/after dependency graphs using Part 1 services. Successful graph resolution does **not** guarantee source, binary, or runtime compatibility.

## Components

- `UpgradeSimulationController` (`POST /api/upgrades/simulate`) — thin REST controller delegating to `UpgradeSimulationService`.
- `UpgradeSimulationService` — loads an immutable original snapshot, resolves `before` graphs via `DependencyContextGraphApiService`, applies upgrades to a separate working copy via `MavenPomVersionUpdater`, resolves `after` graphs for the same build contexts, and returns paired before/after responses.
- `MavenPomVersionUpdater` — XXE-hardened DOM discovery + targeted text-span version replacement preserving unrelated POM content, comments, and formatting.

## Declaration Control Sources (`VersionControlSource`)

| Source | Meaning | Modifiable? |
|---|---|---|
| `DIRECT_DEPENDENCY` | Literal `<version>` in `<dependencies>` | Yes |
| `DEPENDENCY_MANAGEMENT` | Literal `<version>` in `<dependencyManagement>` | Yes |
| `PROPERTY` | `<version>${prop}</version>` defined in local snapshot `<properties>` | Yes (unless shared by multiple distinct dependencies) |
| `PARENT_POM` | Inherited from a parent POM (`modifiable = true` only when in snapshot) | Snapshot only |
| `IMPORTED_BOM` | Managed by an imported BOM (`scope=import, type=pom`) | **No** (refused with `UNSUPPORTED`) |
| `PROFILE_DIRECT_DEPENDENCY` | Literal `<version>` inside `<profile><dependencies>` | Yes |
| `PROFILE_DEPENDENCY_MANAGEMENT` | Literal `<version>` inside `<profile><dependencyManagement>` | Yes |
| `PROFILE_PROPERTY` | `<version>${prop}</version>` inside `<profile><properties>` | Yes |
| `UNKNOWN` | Controlling declaration could not be established | No |

## Upgrade Application Statuses (`UpgradeApplicationStatus`)

- `APPLIED`: Version updated in the working snapshot.
- `AMBIGUOUS`: Multiple modifiable declarations match (supply `sourceFile` and/or `profileId` to disambiguate), **or** a property is shared by multiple distinct dependencies. No edit is performed.
- `UNSUPPORTED`: Declaration is controlled externally (e.g., `IMPORTED_BOM`, external `PARENT_POM`, external/CLI property) or cannot be safely edited without risking unrelated changes.
- `NOT_FOUND`: No matching declaration was found.
- `UNCHANGED`: Declaration is already at `targetVersion`.

## Request Example

```json
{
  "buildFiles": [
    {
      "filePath": "pom.xml",
      "content": "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">...</project>"
    }
  ],
  "upgrades": [
    {
      "groupId": "com.test",
      "artifactId": "lib",
      "targetVersion": "2.0",
      "sourceFile": "pom.xml",
      "profileId": null
    }
  ],
  "offline": true,
  "localRepositoryPath": "/path/to/local-repo",
  "maxContexts": 16
}
```

Either `repositoryUrl` or a non-empty `buildFiles` list is required. `upgrades` must contain at least one proposal.

## Response Structure

- `project`: `{ repositoryUrl, commitSha }` (nullable when using direct `buildFiles`).
- `simulationStatus`: `SIMULATED`, `PARTIAL`, `NO_CHANGES`, or `FAILED`.
- `summary`: Upgrade status counts plus `before`/`after` complete/partial/failed graph counts.
- `upgrades[]`: Per-proposal outcome with `status`, `previousVersion`, `updatedVersion`, `controlSource`, `sourceFile`, `profileId`, `propertyName`, `message`, and `candidates[]`.
- `contexts[]`: Each context pairs `before` and `after` `ContextGraphResponse` objects using the same `contextId`.
- `diagnostics[]`: Combined diagnostics from context generation and before/after resolution.
- `compatibilityNote`: Explicit disclaimer that graph resolution does not prove compatibility.

## Limitations

- Does **not** perform before/after graph diffing, impact signatures, context reduction, Docker validation, or risk scoring (reserved for Parts 2 and 3).
- Does not silently override `IMPORTED_BOM` or external `PARENT_POM` versions.
- Only single-property expressions (`${prop}`) are automatically resolved for property editing; compound expressions (e.g., `${major}.${minor}`) are not rewritten.
