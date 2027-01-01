package com.upgradeguard.dependency.persistence;

import com.upgradeguard.common.exception.BadRequestException;
import com.upgradeguard.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DependencyGraphV1ServiceTest {

    @Mock
    private DependencySnapshotRepository snapshotRepository;

    @Test
    void shouldReturnDeterministicPagedDependenciesAndDerivedEdgesForOwner() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "abc123", "baseline-jdk21", "COMPLETED", true, "[]"
        );
        DependencySnapshotModuleEntity moduleA = new DependencySnapshotModuleEntity(
                "module-a/pom.xml", "com.example:module-a:1.0.0", true, "[]", "[]"
        );
        moduleA.addNode(new DependencySnapshotNodeEntity(
                "com.example:zeta:jar:1.0.0", "com.example", "zeta", "1.0.0", "jar", "", "compile", false, true, 1, true, "com.example:module-a:1.0.0"
        ));
        moduleA.addNode(new DependencySnapshotNodeEntity(
                "com.example:alpha:jar:1.0.0", "com.example", "alpha", "1.0.0", "jar", "", "compile", false, true, 1, true, "com.example:module-a:1.0.0"
        ));
        moduleA.addNode(new DependencySnapshotNodeEntity(
                "com.example:leaf:jar:2.0.0", "com.example", "leaf", "2.0.0", "jar", "", "runtime", false, false, 2, true, "com.example:alpha:jar:1.0.0"
        ));
        snapshot.addModule(moduleA);

        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));

        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);
        var page0 = service.getDependencies(ownerId, snapshot.getId(), null, 0, 2);

        assertEquals(2, page0.data().nodes().size());
        assertEquals("com.example:alpha:jar:1.0.0", page0.data().nodes().get(0).nodeKey());
        assertEquals("com.example:zeta:jar:1.0.0", page0.data().nodes().get(1).nodeKey());
        assertEquals(3L, page0.pagination().totalElements());
        assertEquals(2, page0.pagination().totalPages());
        assertEquals(2, page0.data().edges().size());

        var page1 = service.getDependencies(ownerId, snapshot.getId(), null, 1, 2);
        assertEquals(1, page1.data().nodes().size());
        assertEquals("com.example:leaf:jar:2.0.0", page1.data().nodes().get(0).nodeKey());
        assertEquals(1, page1.data().edges().size());
        assertEquals("com.example:alpha:jar:1.0.0", page1.data().edges().get(0).fromNodeKey());
    }

    @Test
    void shouldHandleEmptyGraphCleanly() {
        UUID ownerId = UUID.randomUUID();
        DependencySnapshotEntity empty = new DependencySnapshotEntity(
                UUID.randomUUID(), ownerId, null, "abc123", "baseline-jdk21", "COMPLETED", true, "[]"
        );
        when(snapshotRepository.findByIdAndOwnerUserId(empty.getId(), ownerId))
                .thenReturn(Optional.of(empty));

        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);
        var result = service.getDependencies(ownerId, empty.getId(), null, 0, 50);

        assertTrue(result.data().modules().isEmpty());
        assertTrue(result.data().nodes().isEmpty());
        assertTrue(result.data().edges().isEmpty());
        assertEquals(0L, result.pagination().totalElements());
        assertEquals(0, result.pagination().totalPages());
    }

    @Test
    void shouldDenyCrossUserAndMissingSnapshotAccess() {
        UUID ownerId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();

        when(snapshotRepository.findByIdAndOwnerUserId(snapshotId, otherUserId))
                .thenReturn(Optional.empty());
        when(snapshotRepository.findByIdAndOwnerUserId(snapshotId, ownerId))
                .thenReturn(Optional.empty());

        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);
        assertThrows(ResourceNotFoundException.class,
                () -> service.getDependencies(otherUserId, snapshotId, null, 0, 50));
        assertThrows(ResourceNotFoundException.class,
                () -> service.getDependencies(ownerId, snapshotId, null, 0, 50));
    }

    @Test
    void shouldEnforcePaginationBounds() {
        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);
        UUID ownerId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();

        assertThrows(BadRequestException.class, () -> service.getDependencies(ownerId, snapshotId, null, -1, 50));
        assertThrows(BadRequestException.class, () -> service.getDependencies(ownerId, snapshotId, null, 0, 0));
        assertThrows(BadRequestException.class, () -> service.getDependencies(ownerId, snapshotId, null, 0, 201));
    }

    @Test
    void shouldCompareTwoOwnedSnapshotsDeterministicallyAndRejectUnownedCandidate() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();

        DependencySnapshotEntity base = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-1", "baseline-jdk21", "COMPLETED", true, "[]"
        );
        DependencySnapshotModuleEntity baseMod = new DependencySnapshotModuleEntity("pom.xml", "com.example:app:1.0.0", true, "[]", "[]");
        baseMod.addNode(new DependencySnapshotNodeEntity("com.example:same:jar:1.0.0", "com.example", "same", "1.0.0", "jar", "", "compile", false, true, 1, true, null));
        baseMod.addNode(new DependencySnapshotNodeEntity("com.example:up:jar:1.0.0", "com.example", "up", "1.0.0", "jar", "", "compile", false, true, 1, true, null));
        baseMod.addNode(new DependencySnapshotNodeEntity("com.example:old:jar:1.0.0", "com.example", "old", "1.0.0", "jar", "", "compile", false, true, 1, true, null));
        base.addModule(baseMod);

        DependencySnapshotEntity cand = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-2", "baseline-jdk21", "COMPLETED", true, "[]"
        );
        DependencySnapshotModuleEntity candMod = new DependencySnapshotModuleEntity("pom.xml", "com.example:app:1.0.0", true, "[]", "[]");
        candMod.addNode(new DependencySnapshotNodeEntity("com.example:same:jar:1.0.0", "com.example", "same", "1.0.0", "jar", "", "compile", false, true, 1, true, null));
        candMod.addNode(new DependencySnapshotNodeEntity("com.example:up:jar:2.0.0", "com.example", "up", "2.0.0", "jar", "", "compile", false, true, 1, true, null));
        candMod.addNode(new DependencySnapshotNodeEntity("com.example:added:jar:1.0.0", "com.example", "added", "1.0.0", "jar", "", "compile", false, true, 1, true, null));
        cand.addModule(candMod);

        when(snapshotRepository.findByIdAndOwnerUserId(base.getId(), ownerId)).thenReturn(Optional.of(base));
        when(snapshotRepository.findByIdAndOwnerUserId(cand.getId(), ownerId)).thenReturn(Optional.of(cand));

        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);
        var diff = service.compareSnapshots(ownerId, base.getId(), cand.getId(), 0, 50);

        assertEquals(1, diff.data().summary().upgradedCount());
        assertEquals(1, diff.data().summary().addedCount());
        assertEquals(1, diff.data().summary().removedCount());
        assertEquals(1, diff.data().summary().unchangedCount());
        assertEquals(3, diff.data().changes().size());
        assertEquals("ADDED", diff.data().changes().get(0).changeType());
        assertEquals("REMOVED", diff.data().changes().get(1).changeType());
        assertEquals("UPGRADED", diff.data().changes().get(2).changeType());

        UUID foreignId = UUID.randomUUID();
        when(snapshotRepository.findByIdAndOwnerUserId(foreignId, ownerId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class,
                () -> service.compareSnapshots(ownerId, base.getId(), foreignId, 0, 50));
    }

    @Test
    void shouldNotLeakEdgesAcrossModulesDuringPagination() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "abc123", "baseline-jdk21", "COMPLETED", true, "[]"
        );

        DependencySnapshotModuleEntity moduleB = new DependencySnapshotModuleEntity(
                "module-b/pom.xml", "com.example:module-b:1.0.0", true, "[]", "[]"
        );
        moduleB.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "", "compile",
                false, true, 1, true, "com.example:module-b:1.0.0"
        ));

        DependencySnapshotModuleEntity moduleA = new DependencySnapshotModuleEntity(
                "module-a/pom.xml", "com.example:module-a:1.0.0", true, "[]", "[]"
        );
        moduleA.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "", "compile",
                false, true, 1, true, "com.example:module-a:1.0.0"
        ));

        // Add moduleB first to also verify deterministic sorting by moduleSourceFile.
        snapshot.addModule(moduleB);
        snapshot.addModule(moduleA);

        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));

        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);

        var page0 = service.getDependencies(ownerId, snapshot.getId(), null, 0, 1);
        assertEquals(1, page0.data().nodes().size());
        assertEquals("module-a/pom.xml", page0.data().nodes().get(0).moduleSourceFile());
        assertEquals(1, page0.data().edges().size());
        assertEquals("module-a/pom.xml", page0.data().edges().get(0).moduleSourceFile());
        assertEquals("com.example:module-a:1.0.0", page0.data().edges().get(0).fromNodeKey());

        var page1 = service.getDependencies(ownerId, snapshot.getId(), null, 1, 1);
        assertEquals(1, page1.data().nodes().size());
        assertEquals("module-b/pom.xml", page1.data().nodes().get(0).moduleSourceFile());
        assertEquals(1, page1.data().edges().size());
        assertEquals("module-b/pom.xml", page1.data().edges().get(0).moduleSourceFile());
        assertEquals("com.example:module-b:1.0.0", page1.data().edges().get(0).fromNodeKey());
    }

    @Test
    void shouldCompareSameCoordinatesSeparatelyAcrossModules() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();

        DependencySnapshotEntity base = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-1", "baseline-jdk21", "COMPLETED", true, "[]"
        );
        DependencySnapshotModuleEntity baseModB = new DependencySnapshotModuleEntity(
                "module-b/pom.xml", "com.example:module-b:1.0.0", true, "[]", "[]"
        );
        baseModB.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:2.0.0", "com.example", "shared", "2.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        baseModB.addNode(new DependencySnapshotNodeEntity(
                "com.example:only-b:jar:1.0.0", "com.example", "only-b", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        DependencySnapshotModuleEntity baseModA = new DependencySnapshotModuleEntity(
                "module-a/pom.xml", "com.example:module-a:1.0.0", true, "[]", "[]"
        );
        baseModA.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        baseModA.addNode(new DependencySnapshotNodeEntity(
                "com.example:only-b:jar:1.0.0", "com.example", "only-b", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        base.addModule(baseModB);
        base.addModule(baseModA);

        DependencySnapshotEntity cand = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-2", "baseline-jdk21", "COMPLETED", true, "[]"
        );
        DependencySnapshotModuleEntity candModA = new DependencySnapshotModuleEntity(
                "module-a/pom.xml", "com.example:module-a:1.0.0", true, "[]", "[]"
        );
        candModA.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        candModA.addNode(new DependencySnapshotNodeEntity(
                "com.example:only-b:jar:1.0.0", "com.example", "only-b", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        DependencySnapshotModuleEntity candModB = new DependencySnapshotModuleEntity(
                "module-b/pom.xml", "com.example:module-b:1.0.0", true, "[]", "[]"
        );
        candModB.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:3.0.0", "com.example", "shared", "3.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        cand.addModule(candModA);
        cand.addModule(candModB);

        when(snapshotRepository.findByIdAndOwnerUserId(base.getId(), ownerId)).thenReturn(Optional.of(base));
        when(snapshotRepository.findByIdAndOwnerUserId(cand.getId(), ownerId)).thenReturn(Optional.of(cand));

        DependencyGraphV1Service service = new DependencyGraphV1Service(snapshotRepository);
        var diff = service.compareSnapshots(ownerId, base.getId(), cand.getId(), 0, 50);

        assertEquals(2, diff.data().summary().unchangedCount());
        assertEquals(1, diff.data().summary().upgradedCount());
        assertEquals(1, diff.data().summary().removedCount());
        assertEquals(0, diff.data().summary().addedCount());
        assertEquals(2, diff.data().changes().size());

        assertEquals("only-b", diff.data().changes().get(0).artifactId());
        assertEquals("REMOVED", diff.data().changes().get(0).changeType());
        assertEquals("1.0.0", diff.data().changes().get(0).fromVersion());
        assertNull(diff.data().changes().get(0).toVersion());

        assertEquals("shared", diff.data().changes().get(1).artifactId());
        assertEquals("UPGRADED", diff.data().changes().get(1).changeType());
        assertEquals("2.0.0", diff.data().changes().get(1).fromVersion());
        assertEquals("3.0.0", diff.data().changes().get(1).toVersion());
    }
}
