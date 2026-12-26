# Context-Aware Maven Effective Model Building

This document describes the implemented behavior of `MavenBuildContext`, profile activation integration, and effective model construction in `upgradeguard-backend`.

## `MavenBuildContext`

`MavenBuildContext` (`com.upgradeguard.dependency.discovery.MavenBuildContext`) models a target Maven build environment independently of the host JVM:

- `jdkVersion`: Target JDK version (e.g., `"17.0.12"`, `"21"`). Exposed to Maven as `java.version`.
- `osName`, `osFamily`, `osArch`, `osVersion`: Target OS attributes. Exposed as `os.name`, `os.arch`, `os.version`. When `osName` is omitted and `osFamily` is provided (`unix`, `windows`, `mac`), `MavenEffectiveModelBuilder` synthesizes a standard `os.name` (`Linux`, `Windows`, `Mac OS X`) so parent POM OS activators evaluate without reading host OS properties.
- `systemProperties`: Target system properties supplied to `DefaultModelBuildingRequest.setSystemProperties(...)`. Host `System.getProperties()` are never copied into target model-building requests.
- `userProperties`: Target Maven CLI user properties (`-Dkey=value`) supplied to `DefaultModelBuildingRequest.setUserProperties(...)` and evaluated with higher precedence than `systemProperties` in `MavenProfileActivationEvaluator`.
- `projectDirectory`: Base directory used for `<file><exists>` / `<file><missing>` profile activation. When `null`, `MavenEffectiveModelBuilder` defaults to each staged POM's parent directory.
- `explicitlyActiveProfiles` / `explicitlyInactiveProfiles`: Equivalent to Maven `-P` / `-P!` flags.

## Profile Activation Integration

For each staged POM when a `MavenBuildContext` is provided:
1. `MavenProfileDiscovery` extracts profile definitions from the POM.
2. `MavenProfileActivationEvaluator` evaluates automatic conditions (JDK, OS, property, negated property, file) and `activeByDefault` semantics (deactivating `activeByDefault` profiles when another profile in the same POM activates).
3. Evaluated active profiles and `explicitlyActiveProfiles` are passed to `DefaultModelBuildingRequest.setActiveProfileIds(...)`; non-activated profiles in the POM and `explicitlyInactiveProfiles` are passed to `setInactiveProfileIds(...)`.
4. If profile discovery or activation evaluation encounters an unsupported or unresolved expression (e.g., an unresolved `${...}` in a file activation path), a `WARNING` `DiscoveryDiagnostic` is recorded and model building continues.

## Managed Dependency Provenance

`MavenEffectiveModelBuilder` enables `setLocationTracking(true)` on `DefaultModelBuildingRequest` and inspects `Dependency.getLocation("")` for each managed dependency in the effective model:
- `LOCAL`: Defined in the current POM's `<dependencyManagement>`.
- `PARENT_POM`: Inherited from an ancestor POM in `ModelBuildingResult.getModelIds()`.
- `IMPORTED_BOM`: Imported via a `type=pom, scope=import` BOM declaration.
- `UNKNOWN`: Provenance could not be established from Maven's model-building metadata.

## Known Limitations

- `MavenEffectiveModelBuilder` resolves effective POM `<dependencies>` and `<dependencyManagement>` only; full transitive dependency graph resolution (Aether / Maven Resolver) is not yet implemented.
- `MavenCentralModelResolver` resolves external parent POMs and BOMs only from Maven Central (`https://repo.maven.apache.org/maven2/`); custom `<repositories>` in POMs are not yet queried.
- `MavenEffectiveModelBuilderTest` includes tests that fetch parent/BOM POMs from Maven Central over HTTP.
