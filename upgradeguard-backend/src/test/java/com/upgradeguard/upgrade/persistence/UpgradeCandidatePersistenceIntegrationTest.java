package com.upgradeguard.upgrade.persistence;

import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotModuleEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotNodeEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.identity.dto.AuthDtos.IssuedSession;
import com.upgradeguard.identity.dto.AuthDtos.RegisterRequest;
import com.upgradeguard.identity.service.AuthService;
import com.upgradeguard.project.service.ProjectOwnershipService;
import com.upgradeguard.repository.entity.RepositoryConnection;
import com.upgradeguard.repository.repository.RepositoryConnectionRepository;
import com.upgradeguard.upgrade.service.MavenMetadataVersionSource;
import com.upgradeguard.upgrade.service.MavenMetadataVersionSource.MetadataLookupResult;
import com.upgradeguard.upgrade.service.UpgradeCandidateDiscoveryService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class UpgradeCandidatePersistenceIntegrationTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private ProjectOwnershipService projectService;

    @Autowired
    private RepositoryConnectionRepository repositoryConnectionRepository;

    @Autowired
    private DependencySnapshotRepository snapshotRepository;

    @Autowired
    private UpgradeCandidateDiscoveryService discoveryService;

    @MockitoBean
    private MavenMetadataVersionSource metadataVersionSource;

    @Test
    void shouldPersistCandidatesIdempotentlyAndEnforceOwnership() {
        IssuedSession userA = authService.register(
                new RegisterRequest("ug21-a-" + UUID.randomUUID() + "@upgradeguard.dev", "VeryStrongPassword!2026", "UG21 A"),
                "127.0.0.1"
        );
        IssuedSession userB = authService.register(
                new RegisterRequest("ug21-b-" + UUID.randomUUID() + "@upgradeguard.dev", "VeryStrongPassword!2026", "UG21 B"),
                "127.0.0.1"
        );

        UUID userAId = userA.response().user().id();
        UUID userBId = userB.response().user().id();
        var projectA = projectService.createProject(userAId, "UG21 Project", "Test");
        RepositoryConnection repoA = repositoryConnectionRepository.save(new RepositoryConnection(
                projectA.id(),
                "https://github.com/example/ug21-sample",
                "GITHUB"
        ));

        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoA.getId(), userAId, null, "sha-ug21", "baseline-jdk21", "COMPLETED", true, "[]"
        );
        DependencySnapshotModuleEntity module = new DependencySnapshotModuleEntity(
                "pom.xml", "com.example:ug21-app:1.0.0", true, "[]", "[]"
        );
        module.addNode(new DependencySnapshotNodeEntity(
                "com.example:demo:jar:1.0.0", "com.example", "demo", "1.0.0", "jar", "", "compile",
                false, true, 1, true, null
        ));
        snapshot.addModule(module);
        snapshotRepository.saveAndFlush(snapshot);

        when(metadataVersionSource.lookupVersions("com.example", "demo"))
                .thenReturn(MetadataLookupResult.found(List.of("1.0.0", "1.1.0", "1.2.0"), "fixture://maven-metadata.xml"));

        var firstRun = discoveryService.discoverAndPersist(userAId, snapshot.getId());
        var secondRun = discoveryService.discoverAndPersist(userAId, snapshot.getId());
        assertEquals(1, firstRun.candidates().size());
        assertEquals(1, secondRun.candidates().size());
        assertEquals("1.2.0", secondRun.candidates().get(0).candidateVersion());

        var loaded = discoveryService.getCandidates(userAId, snapshot.getId());
        assertEquals(1, loaded.candidates().size());
        assertEquals("MINOR", loaded.candidates().get(0).updateType());

        assertThrows(ResourceNotFoundException.class, () -> discoveryService.getCandidates(userBId, snapshot.getId()));
        assertThrows(ResourceNotFoundException.class, () -> discoveryService.discoverAndPersist(userBId, snapshot.getId()));
    }
}
