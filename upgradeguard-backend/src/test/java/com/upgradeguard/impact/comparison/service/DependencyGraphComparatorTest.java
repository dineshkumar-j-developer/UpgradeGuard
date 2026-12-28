package com.upgradeguard.impact.comparison.service;

import com.upgradeguard.dependency.dto.ContextGraphResponse;
import com.upgradeguard.dependency.dto.GraphEdgeResponse;
import com.upgradeguard.dependency.dto.GraphNodeResponse;
import com.upgradeguard.dependency.dto.ModuleGraphResponse;
import com.upgradeguard.dependency.dto.UnresolvedArtifactResponse;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DependencyGraphComparatorTest {

    private final DependencyGraphComparator comparator = new DependencyGraphComparator();

    @Test
    void shouldReportNoChangesForIdenticalCompleteGraphs() {
        GraphNodeResponse node = new GraphNodeResponse(
                "com.a:lib:jar:1.0", "com.a", "lib", "jar", "", "1.0",
                "compile", false, 1, true, List.of(), null
        );
        GraphEdgeResponse edge = new GraphEdgeResponse(
                "com.app:root:1.0", "com.a:lib:jar:1.0", "compile", false, List.of(), "1.0", false
        );
        ContextGraphResponse ctx = new ContextGraphResponse(
                "ctx-1", "21", null, Map.of(), Set.of(), Set.of(), true, "COMPLETE",
                List.of(new ModuleGraphResponse("com.app:root:1.0", "pom.xml", true, "COMPLETE",
                        List.of(node), List.of(edge), List.of(), List.of(), List.of())),
                List.of()
        );

        ContextComparisonResponse result = comparator.compare(ctx, ctx);

        assertFalse(result.hasChanges());
        assertEquals("FULL", result.comparisonConfidence());
        assertTrue(result.moduleComparisons().get(0).changes().isEmpty());
    }

    @Test
    void shouldClassifyAllChangeTypesDeterministicallyOnCompleteGraphs() {
        ModuleGraphResponse before = new ModuleGraphResponse(
                "com.app:root:1.0", "pom.xml", true, "COMPLETE",
                List.of(
                        new GraphNodeResponse("com.a:ver:jar:1.0", "com.a", "ver", "jar", "", "1.0", "compile", false, 1, true, List.of(), null),
                        new GraphNodeResponse("com.a:scope:jar:1.0", "com.a", "scope", "jar", "", "1.0", "compile", false, 1, true, List.of(), null),
                        new GraphNodeResponse("com.a:rel:jar:1.0", "com.a", "rel", "jar", "", "1.0", "compile", false, 2, true, List.of(), null),
                        new GraphNodeResponse("com.a:gone:jar:1.0", "com.a", "gone", "jar", "", "1.0", "compile", false, 1, true, List.of(), null)
                ),
                List.of(
                        new GraphEdgeResponse("com.app:root:1.0", "com.a:ver:jar:1.0", "compile", false, List.of(), "1.0", false)
                ),
                List.of(),
                List.of(new UnresolvedArtifactResponse("com.a:fixed:jar:1.0", "com.app:root:1.0", "missing")),
                List.of()
        );

        ModuleGraphResponse after = new ModuleGraphResponse(
                "com.app:root:1.0", "pom.xml", true, "COMPLETE",
                List.of(
                        new GraphNodeResponse("com.a:ver:jar:2.0", "com.a", "ver", "jar", "", "2.0", "compile", false, 1, true, List.of(), null),
                        new GraphNodeResponse("com.a:scope:jar:1.0", "com.a", "scope", "jar", "", "1.0", "runtime", false, 1, true, List.of(), null),
                        new GraphNodeResponse("com.a:rel:jar:1.0", "com.a", "rel", "jar", "", "1.0", "compile", false, 1, true, List.of(), null),
                        new GraphNodeResponse("com.a:added:jar:3.0", "com.a", "added", "jar", "", "3.0", "compile", false, 1, true, List.of(), null)
                ),
                List.of(
                        new GraphEdgeResponse("com.app:root:1.0", "com.a:ver:jar:2.0", "compile", false, List.of("com.x:excluded"), "2.0", false),
                        new GraphEdgeResponse("com.app:root:1.0", "com.a:added:jar:3.0", "compile", false, List.of(), "3.0", false)
                ),
                List.of(),
                List.of(new UnresolvedArtifactResponse("com.a:broken:jar:9.0", "com.app:root:1.0", "missing")),
                List.of()
        );

        ModuleComparisonResponse cmp = comparator.compareModule("pom.xml", before, after);

        assertTrue(cmp.hasChanges());
        assertEquals("FULL", cmp.comparisonConfidence());
        assertTrue(hasType(cmp, DependencyChangeType.ADDED, "com.a:added:jar"));
        assertTrue(hasType(cmp, DependencyChangeType.REMOVED, "com.a:gone:jar"));
        assertTrue(hasType(cmp, DependencyChangeType.VERSION_CHANGED, "com.a:ver:jar"));
        assertTrue(hasType(cmp, DependencyChangeType.SCOPE_CHANGED, "com.a:scope:jar"));
        assertTrue(hasType(cmp, DependencyChangeType.RELATIONSHIP_CHANGED, "com.a:rel:jar"));
        assertTrue(hasType(cmp, DependencyChangeType.EXCLUSION_CHANGED, "com.a:ver:jar"));
        assertTrue(hasType(cmp, DependencyChangeType.NEWLY_UNRESOLVED, "com.a:broken:jar"));
        assertTrue(hasType(cmp, DependencyChangeType.NEWLY_RESOLVED, "com.a:fixed:jar"));
    }

    @Test
    void shouldNotReportMissingNodeAsRemovedInPartialOrFailedGraphs() {
        ModuleGraphResponse before = new ModuleGraphResponse(
                "com.app:root:1.0", "pom.xml", true, "COMPLETE",
                List.of(new GraphNodeResponse("com.a:lib:jar:1.0", "com.a", "lib", "jar", "", "1.0", "compile", false, 1, true, List.of(), null)),
                List.of(), List.of(), List.of(), List.of()
        );
        ModuleGraphResponse partialAfter = new ModuleGraphResponse(
                "com.app:root:1.0", "pom.xml", false, "PARTIAL",
                List.of(),
                List.of(), List.of(),
                List.of(new UnresolvedArtifactResponse("com.a:lib:jar:2.0", "com.app:root:1.0", "missing")),
                List.of()
        );

        ModuleComparisonResponse partialCmp = comparator.compareModule("pom.xml", before, partialAfter);
        assertEquals("PARTIAL", partialCmp.comparisonConfidence());
        assertFalse(hasType(partialCmp, DependencyChangeType.REMOVED, "com.a:lib:jar"));
        assertTrue(hasType(partialCmp, DependencyChangeType.MISSING_IN_INCOMPLETE_GRAPH, "com.a:lib:jar"));
        assertTrue(hasType(partialCmp, DependencyChangeType.NEWLY_UNRESOLVED, "com.a:lib:jar"));

        ModuleGraphResponse failedAfter = new ModuleGraphResponse(
                "com.app:root:1.0", "pom.xml", false, "FAILED",
                List.of(), List.of(), List.of(),
                List.of(new UnresolvedArtifactResponse("com.a:lib:jar:2.0", "com.app:root:1.0", "missing")),
                List.of()
        );

        ModuleComparisonResponse failedCmp = comparator.compareModule("pom.xml", before, failedAfter);
        assertEquals("UNAVAILABLE", failedCmp.comparisonConfidence());
        assertFalse(hasType(failedCmp, DependencyChangeType.REMOVED, "com.a:lib:jar"));
        assertTrue(hasType(failedCmp, DependencyChangeType.NEWLY_UNRESOLVED, "com.a:lib:jar"));
        assertFalse(failedCmp.diagnostics().isEmpty());
    }

    private boolean hasType(ModuleComparisonResponse cmp, DependencyChangeType type, String key) {
        return cmp.changes().stream()
                .anyMatch(c -> c.changeType() == type && key.equals(c.versionlessKey()));
    }
}
