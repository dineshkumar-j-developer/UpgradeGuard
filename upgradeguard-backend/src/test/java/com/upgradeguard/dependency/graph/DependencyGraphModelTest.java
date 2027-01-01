package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;
import com.upgradeguard.dependency.discovery.GeneratedBuildContext;
import com.upgradeguard.dependency.discovery.MavenBuildContext;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DependencyGraphModelTest {

    @Test
    void shouldProduceDeterministicOrderingRegardlessOfInputOrder() {
        ArtifactCoordinate directA = new ArtifactCoordinate("com.example", "alpha", "jar", "", "1.0.0");
        ArtifactCoordinate directB = new ArtifactCoordinate("com.example", "beta", "jar", "", "2.0.0");
        ArtifactCoordinate transC = new ArtifactCoordinate("com.example", "gamma", "jar", "linux", "3.0.0");

        DependencyGraphNode nodeA = new DependencyGraphNode(
                directA.coordinates(), directA, "", false, 1, true,
                List.of(List.of("root", "com.example:alpha:jar:1.0.0")), null
        );
        DependencyGraphNode nodeB = new DependencyGraphNode(
                directB.coordinates(), directB, "runtime", true, 1, true,
                List.of(
                        List.of("z", "b"),
                        List.of("a", "b"),
                        List.of("a", "b")
                ),
                "2.0.0"
        );
        DependencyGraphNode nodeC = new DependencyGraphNode(
                transC.coordinates(), transC, "compile", false, 2, true,
                List.of(List.of("root", directA.coordinates(), transC.coordinates())), null
        );

        assertTrue(nodeA.isDirect());
        assertFalse(nodeA.isTransitive());
        assertEquals("compile", nodeA.scope());
        assertTrue(nodeC.isTransitive());
        assertEquals(2, nodeB.paths().size());
        assertEquals(List.of("a", "b"), nodeB.paths().get(0));

        DependencyGraphEdge edge1 = new DependencyGraphEdge("com.example:app:1.0.0", directB.coordinates(), "runtime", true, List.of("org.z:z", "org.a:a", "org.a:a"), "2.0.0", false);
        DependencyGraphEdge edge2 = new DependencyGraphEdge("com.example:app:1.0.0", directA.coordinates(), "compile", false, List.of(), "1.0.0", false);
        DependencyGraphEdge edge3 = new DependencyGraphEdge(directA.coordinates(), transC.coordinates(), "compile", false, List.of(), "3.0.0", false);

        assertEquals(List.of("org.a:a", "org.z:z"), edge1.exclusions());

        ModuleDependencyGraph graph1 = new ModuleDependencyGraph(
                "app/pom.xml",
                "com.example:app:1.0.0",
                List.of(nodeC, nodeB, nodeA),
                List.of(edge3, edge1, edge2),
                List.of(),
                List.of(),
                List.of(
                        new DiscoveryDiagnostic("z.xml", "WARNING", "msg2"),
                        new DiscoveryDiagnostic("a.xml", "ERROR", "msg1")
                ),
                true
        );

        ModuleDependencyGraph graph2 = new ModuleDependencyGraph(
                "app/pom.xml",
                "com.example:app:1.0.0",
                List.of(nodeA, nodeC, nodeB),
                List.of(edge2, edge3, edge1),
                List.of(),
                List.of(),
                List.of(
                        new DiscoveryDiagnostic("a.xml", "ERROR", "msg1"),
                        new DiscoveryDiagnostic("z.xml", "WARNING", "msg2")
                ),
                true
        );

        assertEquals(graph1, graph2);
        assertTrue(DependencyGraphValidator.validate(graph1).isEmpty());
        assertDoesNotThrow(() -> DependencyGraphValidator.validateOrThrow(graph1));
    }

    @Test
    void shouldDetectDuplicateNodesMissingRefsSelfLoopsAndDuplicateEdges() {
        ArtifactCoordinate coord = new ArtifactCoordinate("com.example", "dup", "jar", "", "1.0.0");
        DependencyGraphNode node1 = new DependencyGraphNode(coord.coordinates(), coord, "compile", false, 1, true, List.of(), null);
        DependencyGraphNode node2 = new DependencyGraphNode(coord.coordinates(), coord, "compile", false, 1, true, List.of(), null);

        DependencyGraphEdge selfLoop = new DependencyGraphEdge(coord.coordinates(), coord.coordinates(), "compile", false, List.of(), "1.0.0", false);
        DependencyGraphEdge missingFrom = new DependencyGraphEdge("com.missing:from:jar:1.0.0", coord.coordinates(), "compile", false, List.of(), "1.0.0", false);
        DependencyGraphEdge missingTo = new DependencyGraphEdge("com.example:app:1.0.0", "com.missing:to:jar:1.0.0", "compile", false, List.of(), "1.0.0", false);
        DependencyGraphEdge dupEdge1 = new DependencyGraphEdge("com.example:app:1.0.0", coord.coordinates(), "compile", false, List.of(), "1.0.0", false);
        DependencyGraphEdge dupEdge2 = new DependencyGraphEdge("com.example:app:1.0.0", coord.coordinates(), "compile", false, List.of(), "1.0.0", false);

        ModuleDependencyGraph invalid = new ModuleDependencyGraph(
                "pom.xml",
                "com.example:app:1.0.0",
                List.of(node1, node2),
                List.of(selfLoop, missingFrom, missingTo, dupEdge1, dupEdge2),
                List.of(),
                List.of(),
                List.of(),
                true
        );

        List<String> errors = DependencyGraphValidator.validate(invalid);
        assertTrue(errors.stream().anyMatch(e -> e.contains("Duplicate node ID")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("Self-loop edge")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("missing source node")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("missing target node")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("Duplicate edge")));
        assertThrows(IllegalArgumentException.class, () -> DependencyGraphValidator.validateOrThrow(invalid));
    }

    @Test
    void shouldValidateAndDeterministicallyOrderMultiModuleContextGraph() {
        ArtifactCoordinate lib = new ArtifactCoordinate("com.example", "shared-lib", "jar", "", "1.0.0");
        DependencyGraphNode libNode = new DependencyGraphNode(lib.coordinates(), lib, "compile", false, 1, true, List.of(), null);

        ModuleDependencyGraph modB = new ModuleDependencyGraph(
                "module-b/pom.xml",
                "com.example:module-b:1.0.0",
                List.of(libNode),
                List.of(new DependencyGraphEdge("com.example:module-b:1.0.0", lib.coordinates(), "compile", false, List.of(), "1.0.0", false)),
                List.of(),
                List.of(),
                List.of(),
                true
        );
        ModuleDependencyGraph modA = new ModuleDependencyGraph(
                "module-a/pom.xml",
                "com.example:module-a:1.0.0",
                List.of(libNode),
                List.of(new DependencyGraphEdge("com.example:module-a:1.0.0", lib.coordinates(), "compile", false, List.of(), "1.0.0", false)),
                List.of(),
                List.of(),
                List.of(),
                true
        );

        GeneratedBuildContext ctx = new GeneratedBuildContext(
                "baseline-jdk21",
                new MavenBuildContext("21", "Linux", "unix", "amd64", null, Map.of(), Map.of(), null, Set.of(), Set.of()),
                Set.of(),
                Set.of(),
                "BASELINE"
        );

        ContextDependencyGraph contextGraph = new ContextDependencyGraph(ctx, List.of(modB, modA), List.of(), true);
        assertEquals("module-a/pom.xml", contextGraph.moduleGraphs().get(0).sourceFile());
        assertEquals("module-b/pom.xml", contextGraph.moduleGraphs().get(1).sourceFile());
        assertTrue(DependencyGraphValidator.validate(contextGraph).isEmpty());

        ContextDependencyGraph duplicateModules = new ContextDependencyGraph(ctx, List.of(modA, modA), List.of(), true);
        assertTrue(DependencyGraphValidator.validate(duplicateModules).stream()
                .anyMatch(e -> e.contains("Duplicate module graph")));
    }

    @Test
    void shouldHandleNullElementsInModuleAndContextGraphsWithoutCrashing() {
        ArtifactCoordinate coord = new ArtifactCoordinate("com.example", "safe", "jar", "", "1.0.0");
        DependencyGraphNode validNode = new DependencyGraphNode(coord.coordinates(), coord, "compile", false, 1, true, List.of(), null);

        ModuleDependencyGraph withNulls = new ModuleDependencyGraph(
                "pom.xml",
                "com.example:app:1.0.0",
                Arrays.asList(validNode, null),
                Arrays.asList(null, new DependencyGraphEdge("com.example:app:1.0.0", coord.coordinates(), "compile", false, List.of(), "1.0.0", false)),
                Arrays.asList((VersionConflict) null),
                Arrays.asList((UnresolvedArtifact) null),
                Arrays.asList((DiscoveryDiagnostic) null),
                true
        );

        assertNull(withNulls.nodes().get(0));
        assertEquals(validNode, withNulls.nodes().get(1));
        assertEquals(0, ModuleDependencyGraph.NODE_ORDER.compare(null, null));
        assertTrue(ModuleDependencyGraph.NODE_ORDER.compare(null, validNode) < 0);
        assertTrue(ModuleDependencyGraph.NODE_ORDER.compare(validNode, null) > 0);

        List<String> errors = DependencyGraphValidator.validate(withNulls);
        assertTrue(errors.stream().anyMatch(e -> e.contains("null node")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("null edge")));
    }

    @Test
    void shouldKeepStableIdContractConsistentAcrossConstructorStableIdAndValidator() {
        ArtifactCoordinate validCoord = new ArtifactCoordinate("com.example", "lib", "jar", "", "1.2.3");
        DependencyGraphNode normalized = new DependencyGraphNode("   ", validCoord, "compile", false, 1, true, List.of(), null);
        assertEquals(validCoord.coordinates(), normalized.id());
        assertEquals(validCoord.coordinates(), normalized.stableId());

        ModuleDependencyGraph validGraph = new ModuleDependencyGraph(
                "pom.xml",
                "com.example:app:1.0.0",
                List.of(normalized),
                List.of(new DependencyGraphEdge("com.example:app:1.0.0", validCoord.coordinates(), "compile", false, List.of(), "1.2.3", false)),
                List.of(),
                List.of(),
                List.of(),
                true
        );
        assertTrue(DependencyGraphValidator.validate(validGraph).isEmpty());

        DependencyGraphNode missingAll = new DependencyGraphNode("", null, "compile", false, 1, true, List.of(), null);
        assertEquals("", missingAll.id());
        assertEquals("", missingAll.stableId());
        ModuleDependencyGraph invalidGraph = new ModuleDependencyGraph(
                "pom.xml",
                "com.example:app:1.0.0",
                List.of(missingAll),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                false
        );
        List<String> errors = DependencyGraphValidator.validate(invalidGraph);
        assertTrue(errors.stream().anyMatch(e -> e.contains("Node ID must not be blank")));
    }
}
