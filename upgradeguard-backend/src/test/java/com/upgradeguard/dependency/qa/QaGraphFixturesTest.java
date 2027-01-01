package com.upgradeguard.dependency.qa;

import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.graph.DependencyGraphValidator;
import com.upgradeguard.dependency.graph.ModuleDependencyGraph;
import com.upgradeguard.dependency.persistence.DependencyGraphV1Service;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QaGraphFixturesTest {

    @Mock
    private DependencySnapshotRepository snapshotRepository;

    @Test
    void simpleGraphShouldValidateAndOrderDeterministically() {
        ModuleDependencyGraph graph = QaGraphFixtures.simpleGraph();

        assertTrue(DependencyGraphValidator.validate(graph).isEmpty());
        assertTrue(graph.complete());
        assertEquals(2, graph.nodes().size());
        assertEquals("com.example:alpha:jar:1.0.0", graph.nodes().get(0).id());
        assertEquals("com.example:beta:jar:2.1.0", graph.nodes().get(1).id());
        assertEquals("com.example:alpha:jar:1.0.0", graph.edges().get(0).to());
    }

    @Test
    void transitiveGraphShouldPreserveDepthAndMediationPaths() {
        ModuleDependencyGraph graph = QaGraphFixtures.transitiveGraph();

        assertTrue(DependencyGraphValidator.validate(graph).isEmpty());
        assertEquals(3, graph.nodes().size());
        assertTrue(graph.nodes().get(0).isDirect());
        assertEquals(1, graph.nodes().get(0).depth());
        assertTrue(graph.nodes().get(1).isTransitive());
        assertEquals(2, graph.nodes().get(1).depth());
        assertTrue(graph.nodes().get(2).isTransitive());
        assertEquals(3, graph.nodes().get(2).depth());
        assertEquals(4, graph.nodes().get(2).paths().get(0).size());
    }

    @Test
    void unresolvedAndConflictGraphShouldReportIncompleteStateAndConflicts() {
        ModuleDependencyGraph graph = QaGraphFixtures.unresolvedAndConflictGraph();

        assertTrue(DependencyGraphValidator.validate(graph).isEmpty());
        assertFalse(graph.complete());
        assertEquals(1, graph.unresolvedArtifacts().size());
        assertEquals("com.example:missing-lib:jar:9.9.9", graph.unresolvedArtifacts().get(0).coordinates());
        assertEquals(1, graph.versionConflicts().size());
        assertEquals("2.0.0", graph.versionConflicts().get(0).selectedVersion());
        assertEquals("1.0.0", graph.versionConflicts().get(0).overriddenVersion());
        assertEquals(1, graph.diagnostics().size());
    }

    @Test
    void multiModuleSnapshotShouldIsolateEdgesAcrossModulesAndOrderDeterministically() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = QaGraphFixtures.multiModuleSnapshot(ownerId, repoId);

        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), otherUserId))
                .thenReturn(Optional.empty());

        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);

        var page0 = service.getDependencies(ownerId, snapshot.getId(), null, 0, 1);
        assertEquals(4L, page0.pagination().totalElements());
        assertEquals(2, page0.data().modules().size());
        assertEquals("module-a/pom.xml", page0.data().modules().get(0).sourceFile());
        assertEquals("module-b/pom.xml", page0.data().modules().get(1).sourceFile());
        assertEquals("module-a/pom.xml", page0.data().nodes().get(0).moduleSourceFile());
        assertEquals(1, page0.data().edges().size());
        assertEquals("module-a/pom.xml", page0.data().edges().get(0).moduleSourceFile());

        var page1 = service.getDependencies(ownerId, snapshot.getId(), null, 1, 1);
        assertEquals("module-b/pom.xml", page1.data().nodes().get(0).moduleSourceFile());
        assertEquals(1, page1.data().edges().size());
        assertEquals("module-b/pom.xml", page1.data().edges().get(0).moduleSourceFile());

        assertThrows(ResourceNotFoundException.class,
                () -> service.getDependencies(otherUserId, snapshot.getId(), null, 0, 50));
    }

    @Test
    void comparisonFixturesShouldReportAddedRemovedUpgradedAndUnchangedPerModule() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        DependencySnapshotEntity base = QaGraphFixtures.comparisonBaselineSnapshot(ownerId, repoId);
        DependencySnapshotEntity cand = QaGraphFixtures.comparisonCandidateSnapshot(ownerId, repoId);

        when(snapshotRepository.findByIdAndOwnerUserId(base.getId(), ownerId)).thenReturn(Optional.of(base));
        when(snapshotRepository.findByIdAndOwnerUserId(cand.getId(), ownerId)).thenReturn(Optional.of(cand));

        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);
        var diff = service.compareSnapshots(ownerId, base.getId(), cand.getId(), 0, 50);

        assertEquals(1, diff.data().summary().addedCount());
        assertEquals(1, diff.data().summary().removedCount());
        assertEquals(1, diff.data().summary().upgradedCount());
        assertEquals(2, diff.data().summary().unchangedCount());

        assertEquals(3, diff.data().changes().size());
        assertEquals("new-lib", diff.data().changes().get(0).artifactId());
        assertEquals("ADDED", diff.data().changes().get(0).changeType());
        assertEquals("old-lib", diff.data().changes().get(1).artifactId());
        assertEquals("REMOVED", diff.data().changes().get(1).changeType());
        assertEquals("shared", diff.data().changes().get(2).artifactId());
        assertEquals("UPGRADED", diff.data().changes().get(2).changeType());
        assertEquals("2.0.0", diff.data().changes().get(2).fromVersion());
        assertEquals("3.0.0", diff.data().changes().get(2).toVersion());
    }
}
