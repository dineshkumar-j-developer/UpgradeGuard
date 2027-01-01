package com.upgradeguard.impact.persistence;

import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.identity.dto.AuthDtos.IssuedSession;
import com.upgradeguard.identity.dto.AuthDtos.RegisterRequest;
import com.upgradeguard.identity.service.AuthService;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.project.service.ProjectOwnershipService;
import com.upgradeguard.repository.entity.RepositoryConnection;
import com.upgradeguard.repository.repository.RepositoryConnectionRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class ImpactFindingPersistenceIntegrationTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private ProjectOwnershipService projectService;

    @Autowired
    private RepositoryConnectionRepository repositoryConnectionRepository;

    @Autowired
    private DependencySnapshotRepository snapshotRepository;

    @Autowired
    private ImpactFindingPersistenceService findingService;

    @Test
    void shouldPersistImpactFindingsIdempotentlyAndEnforceOwnership() {
        IssuedSession userA = authService.register(
                new RegisterRequest("ug26-a-" + UUID.randomUUID() + "@upgradeguard.dev", "VeryStrongPassword!2026", "UG26 A"),
                "127.0.0.1"
        );
        IssuedSession userB = authService.register(
                new RegisterRequest("ug26-b-" + UUID.randomUUID() + "@upgradeguard.dev", "VeryStrongPassword!2026", "UG26 B"),
                "127.0.0.1"
        );

        UUID userAId = userA.response().user().id();
        UUID userBId = userB.response().user().id();
        var projectA = projectService.createProject(userAId, "UG26 Project", "Test");
        RepositoryConnection repoA = repositoryConnectionRepository.save(new RepositoryConnection(
                projectA.id(),
                "https://github.com/example/ug26-sample",
                "GITHUB"
        ));

        DependencySnapshotEntity snapshot = snapshotRepository.saveAndFlush(new DependencySnapshotEntity(
                repoA.getId(), userAId, null, "sha-ug26", "baseline-jdk21", "PARTIAL", false, "[]"
        ));

        ModuleComparisonResponse mod = new ModuleComparisonResponse(
                "pom.xml",
                "com.example:ug26-app:1.0.0",
                "FAILED",
                "FAILED",
                "UNAVAILABLE",
                false,
                List.of(),
                List.of(new DiagnosticResponse("pom.xml", "ERROR", "Metadata unavailable"))
        );
        ContextComparisonResponse comparison = new ContextComparisonResponse(
                "baseline-jdk21",
                "21",
                null,
                Map.of(),
                Set.of(),
                Set.of(),
                "FAILED",
                "FAILED",
                "UNAVAILABLE",
                false,
                List.of(mod)
        );

        var firstRun = findingService.persistContextImpactFindings(userAId, snapshot.getId(), comparison);
        var secondRun = findingService.persistContextImpactFindings(userAId, snapshot.getId(), comparison);

        assertEquals(1, firstRun.size());
        assertEquals(1, secondRun.size());
        assertEquals(firstRun.get(0).id(), secondRun.get(0).id());
        assertEquals("UNKNOWN", secondRun.get(0).confidenceLevel());
        assertEquals("INSUFFICIENT_EVIDENCE", secondRun.get(0).riskCategory());
        assertEquals(firstRun.get(0).signatureHash(), secondRun.get(0).signatureHash());

        var loaded = findingService.getFindings(userAId, snapshot.getId());
        assertEquals(1, loaded.size());

        assertThrows(ResourceNotFoundException.class, () -> findingService.getFindings(userBId, snapshot.getId()));
        assertThrows(ResourceNotFoundException.class,
                () -> findingService.persistContextImpactFindings(userBId, snapshot.getId(), comparison));
    }
}
