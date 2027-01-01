package com.upgradeguard.upgrade.service;

import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotModuleEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotNodeEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.upgrade.persistence.UpgradeCandidateEntity;
import com.upgradeguard.upgrade.persistence.UpgradeCandidateRepository;
import com.upgradeguard.upgrade.service.MavenMetadataVersionSource.MetadataLookupResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UpgradeCandidateDiscoveryServiceTest {

    @Mock
    private DependencySnapshotRepository snapshotRepository;

    @Mock
    private UpgradeCandidateRepository candidateRepository;

    @Mock
    private MavenMetadataVersionSource metadataVersionSource;

    @Test
    void shouldDiscoverAndPersistDeterministicallyAndDeduplicateMetadataLookups() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-1", "baseline-jdk21", "COMPLETED", true, "[]"
        );

        DependencySnapshotModuleEntity moduleB = new DependencySnapshotModuleEntity(
                "module-b/pom.xml", "com.example:module-b:1.0.0", true, "[]", "[]"
        );
        moduleB.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.0.0", "com.example", "shared", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        DependencySnapshotModuleEntity moduleA = new DependencySnapshotModuleEntity(
                "module-a/pom.xml", "com.example:module-a:1.0.0", true, "[]", "[]"
        );
        moduleA.addNode(new DependencySnapshotNodeEntity(
                "com.example:shared:jar:1.2.0", "com.example", "shared", "1.2.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        moduleA.addNode(new DependencySnapshotNodeEntity(
                "com.example:current:jar:2.0.0", "com.example", "current", "2.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        snapshot.addModule(moduleB);
        snapshot.addModule(moduleA);

        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(candidateRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscGroupIdAscArtifactIdAscClassifierAscCandidateVersionAsc(
                        snapshot.getId(), ownerId
                ))
                .thenReturn(List.of());
        when(metadataVersionSource.lookupVersions("com.example", "shared"))
                .thenReturn(MetadataLookupResult.found(List.of("1.0.0", "1.2.0", "1.5.0", "2.0.0-RC1"), "https://repo.example/shared/maven-metadata.xml"));
        when(metadataVersionSource.lookupVersions("com.example", "current"))
                .thenReturn(MetadataLookupResult.found(List.of("2.0.0"), "https://repo.example/current/maven-metadata.xml"));
        when(candidateRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        UpgradeCandidateDiscoveryService service = new UpgradeCandidateDiscoveryService(
                snapshotRepository, candidateRepository, metadataVersionSource
        );
        var result = service.discoverAndPersist(ownerId, snapshot.getId());

        verify(metadataVersionSource, times(1)).lookupVersions("com.example", "shared");
        verify(candidateRepository, never()).deleteAll(anyList());

        assertEquals(2, result.candidates().size());
        assertTrue(result.diagnostics().isEmpty());

        var first = result.candidates().get(0);
        assertEquals("module-a/pom.xml", first.moduleSourceFile());
        assertEquals("1.2.0", first.currentVersion());
        assertEquals("1.5.0", first.candidateVersion());
        assertEquals("MINOR", first.updateType());
        assertTrue(first.rationale().contains("1.5.0"));

        var second = result.candidates().get(1);
        assertEquals("module-b/pom.xml", second.moduleSourceFile());
        assertEquals("1.0.0", second.currentVersion());
        assertEquals("1.5.0", second.candidateVersion());
        assertEquals("MINOR", second.updateType());
    }

    @Test
    void shouldRecordDiagnosticsForUnresolvedNonConcreteAndUnavailableMetadata() {
        UUID ownerId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                UUID.randomUUID(), ownerId, null, "sha-2", "baseline-jdk21", "PARTIAL", false, "[]"
        );
        DependencySnapshotModuleEntity module = new DependencySnapshotModuleEntity(
                "pom.xml", "com.example:app:1.0.0", false, "[]", "[]"
        );
        module.addNode(new DependencySnapshotNodeEntity(
                "com.example:unresolved:jar:1.0.0", "com.example", "unresolved", "1.0.0", "jar", "", "compile",
                false, true, 1, false, null
        ));
        module.addNode(new DependencySnapshotNodeEntity(
                "com.example:prop:jar:${ver}", "com.example", "prop", "${ver}", "jar", "", "compile",
                false, true, 1, true, null
        ));
        module.addNode(new DependencySnapshotNodeEntity(
                "com.example:offline:jar:1.0.0", "com.example", "offline", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        snapshot.addModule(module);

        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(candidateRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscGroupIdAscArtifactIdAscClassifierAscCandidateVersionAsc(
                        snapshot.getId(), ownerId
                ))
                .thenReturn(List.of());
        when(metadataVersionSource.lookupVersions("com.example", "offline"))
                .thenReturn(MetadataLookupResult.unavailable("https://repo.example/offline/maven-metadata.xml", "Metadata unavailable (HTTP 503)"));

        UpgradeCandidateDiscoveryService service = new UpgradeCandidateDiscoveryService(
                snapshotRepository, candidateRepository, metadataVersionSource
        );
        var result = service.discoverAndPersist(ownerId, snapshot.getId());

        assertTrue(result.candidates().isEmpty());
        assertEquals(3, result.diagnostics().size());
        verify(candidateRepository, never()).deleteAll(anyList());
        verify(candidateRepository, never()).saveAll(anyList());
    }

    @Test
    void shouldReturnPersistedCandidatesWithoutCallingMetadataSourceAndEnforceOwnership() {
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                UUID.randomUUID(), ownerId, null, "sha-3", "baseline-jdk21", "COMPLETED", true, "[]"
        );

        UpgradeCandidateEntity persisted = new UpgradeCandidateEntity(
                snapshot.getId(), snapshot.getRepositoryId(), ownerId,
                "pom.xml", "com.example", "lib", "", "1.0.0", "2.0.0",
                "MAJOR", "https://repo.example/lib/maven-metadata.xml", "Stable MAJOR upgrade."
        );

        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(snapshotRepository.findByIdAndOwnerUserId(snapshotId, otherId))
                .thenReturn(Optional.empty());
        when(candidateRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscGroupIdAscArtifactIdAscClassifierAscCandidateVersionAsc(
                        snapshot.getId(), ownerId
                ))
                .thenReturn(List.of(persisted));

        UpgradeCandidateDiscoveryService service = new UpgradeCandidateDiscoveryService(
                snapshotRepository, candidateRepository, metadataVersionSource
        );

        var result = service.getCandidates(ownerId, snapshot.getId());
        assertEquals(1, result.candidates().size());
        assertEquals("2.0.0", result.candidates().get(0).candidateVersion());
        verifyNoInteractions(metadataVersionSource);

        assertThrows(ResourceNotFoundException.class, () -> service.getCandidates(otherId, snapshotId));
        assertThrows(ResourceNotFoundException.class, () -> service.discoverAndPersist(otherId, snapshotId));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldRetainFailedLookupReplaceSucceededAndRemoveObsoleteCandidates() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-4", "baseline-jdk21", "COMPLETED", true, "[]"
        );
        DependencySnapshotModuleEntity module = new DependencySnapshotModuleEntity(
                "pom.xml", "com.example:app:1.0.0", true, "[]", "[]"
        );
        module.addNode(new DependencySnapshotNodeEntity(
                "com.example:flaky:jar:1.0.0", "com.example", "flaky", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        module.addNode(new DependencySnapshotNodeEntity(
                "com.example:healthy:jar:1.0.0", "com.example", "healthy", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        snapshot.addModule(module);

        UpgradeCandidateEntity existingFlaky = new UpgradeCandidateEntity(
                snapshot.getId(), repoId, ownerId, "pom.xml", "com.example", "flaky", "",
                "1.0.0", "1.2.0", "MINOR", "https://repo.example/flaky/maven-metadata.xml",
                "Previously discovered candidate."
        );
        UpgradeCandidateEntity existingHealthyOutdated = new UpgradeCandidateEntity(
                snapshot.getId(), repoId, ownerId, "pom.xml", "com.example", "healthy", "",
                "1.0.0", "1.1.0", "MINOR", "https://repo.example/healthy/maven-metadata.xml",
                "Outdated candidate."
        );
        UpgradeCandidateEntity existingRemoved = new UpgradeCandidateEntity(
                snapshot.getId(), repoId, ownerId, "pom.xml", "com.example", "removed", "",
                "1.0.0", "2.0.0", "MAJOR", "https://repo.example/removed/maven-metadata.xml",
                "Obsolete candidate."
        );

        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(candidateRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscGroupIdAscArtifactIdAscClassifierAscCandidateVersionAsc(
                        snapshot.getId(), ownerId
                ))
                .thenReturn(List.of(existingFlaky, existingHealthyOutdated, existingRemoved));
        when(metadataVersionSource.lookupVersions("com.example", "flaky"))
                .thenReturn(MetadataLookupResult.unavailable(
                        "https://repo.example/flaky/maven-metadata.xml",
                        "Metadata unavailable (HTTP 503)"
                ));
        when(metadataVersionSource.lookupVersions("com.example", "healthy"))
                .thenReturn(MetadataLookupResult.found(
                        List.of("1.0.0", "1.1.0", "1.4.0"),
                        "https://repo.example/healthy/maven-metadata.xml"
                ));
        when(candidateRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        UpgradeCandidateDiscoveryService service = new UpgradeCandidateDiscoveryService(
                snapshotRepository, candidateRepository, metadataVersionSource
        );
        var result = service.discoverAndPersist(ownerId, snapshot.getId());

        // Flaky candidate retained; healthy replaced with 1.4.0; removed deleted.
        assertEquals(2, result.candidates().size());
        assertEquals("flaky", result.candidates().get(0).artifactId());
        assertEquals("1.2.0", result.candidates().get(0).candidateVersion());
        assertEquals("healthy", result.candidates().get(1).artifactId());
        assertEquals("1.4.0", result.candidates().get(1).candidateVersion());

        assertEquals(1, result.diagnostics().size());
        assertTrue(result.diagnostics().get(0).contains("HTTP 503"));

        var deletedCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(candidateRepository).deleteAll(deletedCaptor.capture());
        verify(candidateRepository).flush();
        List<UpgradeCandidateEntity> deleted = deletedCaptor.getValue();
        assertEquals(2, deleted.size());
        assertTrue(deleted.contains(existingHealthyOutdated));
        assertTrue(deleted.contains(existingRemoved));
        assertFalse(deleted.contains(existingFlaky));

        var savedCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(candidateRepository).saveAll(savedCaptor.capture());
        List<UpgradeCandidateEntity> saved = savedCaptor.getValue();
        assertEquals(1, saved.size());
        assertEquals("healthy", saved.get(0).getArtifactId());
        assertEquals("1.4.0", saved.get(0).getCandidateVersion());
    }
}
