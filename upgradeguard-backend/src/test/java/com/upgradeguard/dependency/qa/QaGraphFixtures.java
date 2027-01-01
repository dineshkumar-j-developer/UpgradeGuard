package com.upgradeguard.dependency.qa;

import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;
import com.upgradeguard.dependency.graph.*;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotModuleEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotNodeEntity;

import java.util.List;
import java.util.UUID;

/**
 * Deterministic QA fixtures for UG-024 covering simple, multi-module, transitive,
 * unresolved, conflict, and snapshot comparison scenarios.
 */
public final class QaGraphFixtures {

    private QaGraphFixtures() {
    }

    public static ModuleDependencyGraph simpleGraph() {
        String root = "com.example:simple-app:1.0.0";
        ArtifactCoordinate alpha = new ArtifactCoordinate("com.example", "alpha", "jar", "", "1.0.0");
        ArtifactCoordinate beta = new ArtifactCoordinate("com.example", "beta", "jar", "", "2.1.0");

        DependencyGraphNode nodeAlpha = new DependencyGraphNode(
                alpha.coordinates(), alpha, "compile", false, 1, true,
                List.of(List.of(root, alpha.coordinates())), "1.0.0"
        );
        DependencyGraphNode nodeBeta = new DependencyGraphNode(
                beta.coordinates(), beta, "test", false, 1, true,
                List.of(List.of(root, beta.coordinates())), "2.1.0"
        );

        DependencyGraphEdge edgeBeta = new DependencyGraphEdge(root, beta.coordinates(), "test", false, List.of(), "2.1.0", false);
        DependencyGraphEdge edgeAlpha = new DependencyGraphEdge(root, alpha.coordinates(), "compile", false, List.of(), "1.0.0", false);

        // Intentionally supply unordered nodes and edges to validate deterministic sorting.
        return new ModuleDependencyGraph(
                "pom.xml",
                root,
                List.of(nodeBeta, nodeAlpha),
                List.of(edgeBeta, edgeAlpha),
                List.of(),
                List.of(),
                List.of(),
                true
        );
    }

    public static ModuleDependencyGraph transitiveGraph() {
        String root = "com.example:transitive-app:1.0.0";
        ArtifactCoordinate direct = new ArtifactCoordinate("com.example", "web-starter", "jar", "", "1.0.0");
        ArtifactCoordinate depth2 = new ArtifactCoordinate("com.example", "json-codec", "jar", "", "1.5.0");
        ArtifactCoordinate depth3 = new ArtifactCoordinate("com.example", "stream-core", "jar", "", "0.9.0");

        DependencyGraphNode n1 = new DependencyGraphNode(
                direct.coordinates(), direct, "compile", false, 1, true,
                List.of(List.of(root, direct.coordinates())), "1.0.0"
        );
        DependencyGraphNode n2 = new DependencyGraphNode(
                depth2.coordinates(), depth2, "runtime", false, 2, true,
                List.of(List.of(root, direct.coordinates(), depth2.coordinates())), "1.5.0"
        );
        DependencyGraphNode n3 = new DependencyGraphNode(
                depth3.coordinates(), depth3, "runtime", true, 3, true,
                List.of(List.of(root, direct.coordinates(), depth2.coordinates(), depth3.coordinates())), "0.9.0"
        );

        DependencyGraphEdge e1 = new DependencyGraphEdge(root, direct.coordinates(), "compile", false, List.of(), "1.0.0", false);
        DependencyGraphEdge e2 = new DependencyGraphEdge(direct.coordinates(), depth2.coordinates(), "runtime", false, List.of(), "1.5.0", false);
        DependencyGraphEdge e3 = new DependencyGraphEdge(depth2.coordinates(), depth3.coordinates(), "runtime", true, List.of(), "0.9.0", false);

        return new ModuleDependencyGraph(
                "pom.xml",
                root,
                List.of(n3, n1, n2),
                List.of(e3, e2, e1),
                List.of(),
                List.of(),
                List.of(),
                true
        );
    }

    public static ModuleDependencyGraph unresolvedAndConflictGraph() {
        String root = "com.example:qa-app:1.0.0";
        ArtifactCoordinate winner = new ArtifactCoordinate("com.example", "shared-util", "jar", "", "2.0.0");
        ArtifactCoordinate missing = new ArtifactCoordinate("com.example", "missing-lib", "jar", "", "9.9.9");

        DependencyGraphNode winnerNode = new DependencyGraphNode(
                winner.coordinates(), winner, "compile", false, 1, true,
                List.of(List.of(root, winner.coordinates())), "2.0.0"
        );
        DependencyGraphNode missingNode = new DependencyGraphNode(
                missing.coordinates(), missing, "compile", false, 1, false,
                List.of(List.of(root, missing.coordinates())), null
        );

        DependencyGraphEdge eWinner = new DependencyGraphEdge(root, winner.coordinates(), "compile", false, List.of(), "2.0.0", false);
        DependencyGraphEdge eMissing = new DependencyGraphEdge(root, missing.coordinates(), "compile", false, List.of(), "9.9.9", false);

        VersionConflict conflict = new VersionConflict(
                "com.example:shared-util:jar",
                "2.0.0",
                "1.0.0",
                "Nearest definition wins",
                List.of(root, winner.coordinates()),
                List.of(root, "com.example:other:jar:1.0.0", "com.example:shared-util:jar:1.0.0")
        );
        UnresolvedArtifact unresolved = new UnresolvedArtifact(
                "com.example:missing-lib:jar:9.9.9",
                root,
                "Artifact not available in offline repository"
        );
        DiscoveryDiagnostic diagnostic = new DiscoveryDiagnostic(
                "pom.xml",
                "WARNING",
                "Unresolved artifact com.example:missing-lib:jar:9.9.9"
        );

        return new ModuleDependencyGraph(
                "pom.xml",
                root,
                List.of(missingNode, winnerNode),
                List.of(eMissing, eWinner),
                List.of(conflict),
                List.of(unresolved),
                List.of(diagnostic),
                false
        );
    }

    public static DependencySnapshotEntity multiModuleSnapshot(UUID ownerId, UUID repoId) {
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "qa-sha-mm", "baseline-jdk21", "COMPLETED", true, "[]"
        );

        // Add module-b before module-a to verify deterministic ordering by sourceFile.
        DependencySnapshotModuleEntity moduleB = new DependencySnapshotModuleEntity(
                "module-b/pom.xml", "com.example:module-b:1.0.0", true, "[]", "[]"
        );
        moduleB.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "",
                "compile", false, true, 1, true, "com.example:module-b:1.0.0"
        ));
        moduleB.addNode(new DependencySnapshotNodeEntity(
                "com.example:b-leaf:jar:2.0.0", "com.example", "b-leaf", "2.0.0", "jar", "",
                "runtime", false, false, 2, true, "com.example:shared:jar:1.0.0"
        ));

        DependencySnapshotModuleEntity moduleA = new DependencySnapshotModuleEntity(
                "module-a/pom.xml", "com.example:module-a:1.0.0", true, "[]", "[]"
        );
        moduleA.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "",
                "compile", false, true, 1, true, "com.example:module-a:1.0.0"
        ));
        moduleA.addNode(new DependencySnapshotNodeEntity(
                "com.example:a-leaf:jar:1.5.0", "com.example", "a-leaf", "1.5.0", "jar", "",
                "compile", false, false, 2, true, "com.example:shared:jar:1.0.0"
        ));

        snapshot.addModule(moduleB);
        snapshot.addModule(moduleA);
        return snapshot;
    }

    public static DependencySnapshotEntity comparisonBaselineSnapshot(UUID ownerId, UUID repoId) {
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "qa-sha-base", "baseline-jdk21", "COMPLETED", true, "[]"
        );

        DependencySnapshotModuleEntity modA = new DependencySnapshotModuleEntity(
                "module-a/pom.xml", "com.example:module-a:1.0.0", true, "[]", "[]"
        );
        modA.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "",
                "compile", false, true, 1, true, null
        ));
        modA.addNode(new DependencySnapshotNodeEntity(
                "com.example:stable-lib:jar:1.0.0", "com.example", "stable-lib", "1.0.0", "jar", "",
                "compile", false, true, 1, true, null
        ));

        DependencySnapshotModuleEntity modB = new DependencySnapshotModuleEntity(
                "module-b/pom.xml", "com.example:module-b:1.0.0", true, "[]", "[]"
        );
        modB.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:2.0.0", "com.example", "shared", "2.0.0", "jar", "",
                "compile", false, true, 1, true, null
        ));
        modB.addNode(new DependencySnapshotNodeEntity(
                "com.example:old-lib:jar:1.0.0", "com.example", "old-lib", "1.0.0", "jar", "",
                "compile", false, true, 1, true, null
        ));

        snapshot.addModule(modB);
        snapshot.addModule(modA);
        return snapshot;
    }

    public static DependencySnapshotEntity comparisonCandidateSnapshot(UUID ownerId, UUID repoId) {
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "qa-sha-cand", "baseline-jdk21", "COMPLETED", true, "[]"
        );

        DependencySnapshotModuleEntity modA = new DependencySnapshotModuleEntity(
                "module-a/pom.xml", "com.example:module-a:1.0.0", true, "[]", "[]"
        );
        modA.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "",
                "compile", false, true, 1, true, null
        ));
        modA.addNode(new DependencySnapshotNodeEntity(
                "com.example:stable-lib:jar:1.0.0", "com.example", "stable-lib", "1.0.0", "jar", "",
                "compile", false, true, 1, true, null
        ));
        modA.addNode(new DependencySnapshotNodeEntity(
                "com.example:new-lib:jar:1.0.0", "com.example", "new-lib", "1.0.0", "jar", "",
                "compile", false, true, 1, true, null
        ));

        DependencySnapshotModuleEntity modB = new DependencySnapshotModuleEntity(
                "module-b/pom.xml", "com.example:module-b:1.0.0", true, "[]", "[]"
        );
        modB.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:3.0.0", "com.example", "shared", "3.0.0", "jar", "",
                "compile", false, true, 1, true, null
        ));

        snapshot.addModule(modA);
        snapshot.addModule(modB);
        return snapshot;
    }
}
