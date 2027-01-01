package com.upgradeguard.impact.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import com.upgradeguard.impact.risk.dto.RiskCategory;
import com.upgradeguard.impact.signature.service.ImpactSignatureGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ImpactFindingPersistenceServiceTest {

    @Mock
    private DependencySnapshotRepository snapshotRepository;

    @Mock
    private ImpactFindingRepository findingRepository;

    private final ImpactSignatureGenerator signatureGenerator = new ImpactSignatureGenerator();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldGenerateIdenticalSha256SignaturesRegardlessOfChangeOrder() {
        UUID ownerId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                UUID.randomUUID(), ownerId, null, "sha-1", "jdk21", "COMPLETED", true, "[]"
        );
        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(findingRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        DependencyChangeResponse c1 = new DependencyChangeResponse(
                DependencyChangeType.VERSION_CHANGED, "com.example:alpha:jar",
                "1.0.0", "1.1.0", "compile", "compile", 1, 1, false, false,
                List.of(), List.of(), null, null, "version bump"
        );
        DependencyChangeResponse c2 = new DependencyChangeResponse(
                DependencyChangeType.ADDED, "com.example:beta:jar",
                null, "2.0.0", null, "runtime", null, 2, null, false,
                List.of(), List.of(), "com.example:alpha:jar:1.1.0", "com.example:beta:jar:2.0.0", "added"
        );

        ContextComparisonResponse ordered = contextComparison("FULL", List.of(c1, c2), List.of());
        ContextComparisonResponse reversed = contextComparison("FULL", List.of(c2, c1), List.of());

        ImpactFindingPersistenceService service = new ImpactFindingPersistenceService(
                snapshotRepository, findingRepository, signatureGenerator, objectMapper
        );

        var first = service.persistContextImpactFindings(ownerId, snapshot.getId(), ordered);
        var second = service.persistContextImpactFindings(ownerId, snapshot.getId(), reversed);

        assertEquals(1, first.size());
        assertEquals(64, first.get(0).signatureHash().length());
        assertEquals(first.get(0).signatureHash(), second.get(0).signatureHash());
        assertEquals("FULL", first.get(0).graphCompleteness());
        assertEquals("HIGH", first.get(0).confidenceLevel());
        assertEquals("MEDIUM", first.get(0).riskCategory());
    }

    @Test
    void shouldNeverCollapseUnavailableOrUnknownEvidenceIntoLowRisk() {
        assertEquals(ConfidenceLevel.UNKNOWN, ImpactFindingPersistenceService.mapConfidence("UNAVAILABLE", false));
        assertEquals(RiskCategory.INSUFFICIENT_EVIDENCE, ImpactFindingPersistenceService.mapRisk("UNAVAILABLE", false, false));
        assertEquals(ConfidenceLevel.MEDIUM, ImpactFindingPersistenceService.mapConfidence("PARTIAL", false));
        assertEquals(RiskCategory.INSUFFICIENT_EVIDENCE, ImpactFindingPersistenceService.mapRisk("PARTIAL", false, false));
        assertEquals(ConfidenceLevel.LOW, ImpactFindingPersistenceService.mapConfidence("PARTIAL", true));
        assertEquals(RiskCategory.CRITICAL, ImpactFindingPersistenceService.mapRisk("PARTIAL", true, true));

        assertThrows(IllegalArgumentException.class, () -> new ImpactFindingEntity(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "pom.xml", "jdk21", "GRAPH_CHANGE", "GRAPH_UNAVAILABLE",
                "LOW", "UNKNOWN", "UNAVAILABLE", "SHA-256", "", "invalid", "[]"
        ));
    }

    @Test
    void shouldPersistDiagnosticsForUnavailableAndPartialModulesAndEnforceOwnership() {
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                UUID.randomUUID(), ownerId, null, "sha-2", "jdk21", "PARTIAL", false, "[]"
        );
        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), otherId))
                .thenReturn(Optional.empty());
        when(findingRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        ContextComparisonResponse unavailable = contextComparison(
                "UNAVAILABLE",
                List.of(),
                List.of(new DiagnosticResponse("pom.xml", "ERROR", "Resolution failed"))
        );

        ImpactFindingPersistenceService service = new ImpactFindingPersistenceService(
                snapshotRepository, findingRepository, signatureGenerator, objectMapper
        );
        var saved = service.persistContextImpactFindings(ownerId, snapshot.getId(), unavailable);

        assertEquals(1, saved.size());
        assertEquals("UNAVAILABLE", saved.get(0).graphCompleteness());
        assertEquals("UNKNOWN", saved.get(0).confidenceLevel());
        assertEquals("INSUFFICIENT_EVIDENCE", saved.get(0).riskCategory());
        assertTrue(saved.get(0).diagnosticsJson().contains("Resolution failed"));
        assertTrue(saved.get(0).diagnosticsJson().contains("confidence=UNKNOWN"));

        assertThrows(ResourceNotFoundException.class, () -> service.getFindings(otherId, snapshot.getId()));
        assertThrows(ResourceNotFoundException.class,
                () -> service.persistContextImpactFindings(otherId, snapshot.getId(), unavailable));
    }

    @Test
    void shouldPreserveExistingFindingsWhenComparisonIsEmptyUnavailableOrPartial() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-3", "jdk21", "COMPLETED", true, "[]"
        );
        ImpactFindingEntity existing = new ImpactFindingEntity(
                snapshot.getId(), repoId, ownerId, "pom.xml", "jdk21",
                "GRAPH_CHANGE", "STRUCTURAL_CHANGE_DETECTED",
                "MEDIUM", "HIGH", "FULL", "SHA-256", "a".repeat(64),
                "Existing finding", "[]"
        );
        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(findingRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscContextKeyAscDimensionAscFindingCodeAscSignatureHashAsc(
                        snapshot.getId(), ownerId
                ))
                .thenReturn(List.of(existing));

        ImpactFindingPersistenceService service = new ImpactFindingPersistenceService(
                snapshotRepository, findingRepository, signatureGenerator, objectMapper
        );

        ContextComparisonResponse emptyComparison = new ContextComparisonResponse(
                "jdk21", "21", null, Map.of(), Set.of(), Set.of(),
                "COMPLETE", "COMPLETE", "FULL", false, List.of()
        );
        var afterEmpty = service.persistContextImpactFindings(ownerId, snapshot.getId(), emptyComparison);
        assertEquals(1, afterEmpty.size());
        assertEquals(existing.getId(), afterEmpty.get(0).id());

        when(findingRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        ContextComparisonResponse unavailable = contextComparison(
                "UNAVAILABLE", List.of(), List.of(new DiagnosticResponse("pom.xml", "ERROR", "Transient failure"))
        );
        var afterUnavailable = service.persistContextImpactFindings(ownerId, snapshot.getId(), unavailable);
        assertTrue(afterUnavailable.stream().anyMatch(f -> f.id().equals(existing.getId())));
        assertTrue(afterUnavailable.stream().anyMatch(f -> "UNKNOWN".equals(f.confidenceLevel())));
        verify(findingRepository, never()).deleteAll(anyList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldPreserveRowIdOnIdenticalPersistenceAndDeleteObsoleteOnlyOnFullEvidence() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-4", "jdk21", "COMPLETED", true, "[]"
        );
        DependencyChangeResponse c1 = new DependencyChangeResponse(
                DependencyChangeType.VERSION_CHANGED, "com.example:alpha:jar",
                "1.0.0", "1.1.0", "compile", "compile", 1, 1, false, false,
                List.of(), List.of(), null, null, "version bump"
        );
        ContextComparisonResponse fullComparison = contextComparison("FULL", List.of(c1), List.of());

        String expectedHash = signatureGenerator.generateForContext(fullComparison).moduleSignatures().get(0).signatureHash();
        ImpactFindingEntity identicalExisting = new ImpactFindingEntity(
                snapshot.getId(), repoId, ownerId, "pom.xml", "jdk21",
                "GRAPH_CHANGE", "STRUCTURAL_CHANGE_DETECTED",
                "MEDIUM", "HIGH", "FULL", "SHA-256", expectedHash,
                "Old summary", "[]"
        );
        ImpactFindingEntity obsoleteExisting = new ImpactFindingEntity(
                snapshot.getId(), repoId, ownerId, "pom.xml", "jdk21",
                "GRAPH_CHANGE", "STRUCTURAL_CHANGE_DETECTED",
                "MEDIUM", "HIGH", "FULL", "SHA-256", "b".repeat(64),
                "Obsolete finding", "[]"
        );

        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(findingRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscContextKeyAscDimensionAscFindingCodeAscSignatureHashAsc(
                        snapshot.getId(), ownerId
                ))
                .thenReturn(List.of(identicalExisting, obsoleteExisting));

        ImpactFindingPersistenceService service = new ImpactFindingPersistenceService(
                snapshotRepository, findingRepository, signatureGenerator, objectMapper
        );
        var reconciled = service.persistContextImpactFindings(ownerId, snapshot.getId(), fullComparison);

        assertEquals(1, reconciled.size());
        assertEquals(identicalExisting.getId(), reconciled.get(0).id());
        assertEquals(expectedHash, reconciled.get(0).signatureHash());

        var deletedCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(findingRepository).deleteAll(deletedCaptor.capture());
        verify(findingRepository).flush();
        verify(findingRepository, never()).saveAll(anyList());
        List<ImpactFindingEntity> deleted = deletedCaptor.getValue();
        assertEquals(1, deleted.size());
        assertEquals(obsoleteExisting.getId(), deleted.get(0).getId());
    }

    @Test
    void shouldPersistApiCompatibilityAndSourceUsageFindingsWithoutDuplicates() {
        UUID ownerId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repoId, ownerId, null, "sha-api", "jdk21", "COMPLETED", true, "[]"
        );
        when(snapshotRepository.findByIdAndOwnerUserId(snapshot.getId(), ownerId))
                .thenReturn(Optional.of(snapshot));
        when(findingRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding breaking =
                new com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding(
                        "api-1111",
                        com.upgradeguard.impact.analyzer.dto.ApiFindingType.METHOD_REMOVED,
                        "com.example", "lib", "1.0", "2.0",
                        "com.example.Client", "oldMethod(1 args)",
                        "src/main/java/App.java", 12,
                        com.upgradeguard.impact.analyzer.dto.CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                        ConfidenceLevel.HIGH,
                        "Method removed",
                        List.of("hierarchyComplete=true"),
                        "c".repeat(64)
                );
        com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding unresolved =
                new com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding(
                        "api-2222",
                        com.upgradeguard.impact.analyzer.dto.ApiFindingType.UNRESOLVED_REFERENCE,
                        "com.example", "lib", "1.0", "2.0",
                        "com.example.*", null,
                        "src/main/java/App.java", 3,
                        com.upgradeguard.impact.analyzer.dto.CompatibilityStatus.UNRESOLVED,
                        ConfidenceLevel.LOW,
                        "Wildcard import unresolved",
                        List.of(),
                        "d".repeat(64)
                );
        com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding insufficient =
                new com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding(
                        "api-3333",
                        com.upgradeguard.impact.analyzer.dto.ApiFindingType.INSUFFICIENT_METADATA,
                        "com.other", "missing", "1.0", "2.0",
                        null, null, null, null,
                        com.upgradeguard.impact.analyzer.dto.CompatibilityStatus.INSUFFICIENT_EVIDENCE,
                        ConfidenceLevel.UNKNOWN,
                        "JAR missing",
                        List.of(),
                        "e".repeat(64)
                );

        com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult apiResult =
                new com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult(
                        "PARTIAL", 2, 1,
                        List.of(breaking, breaking, unresolved, insufficient), // duplicate included intentionally
                        1, 0, 0, 1, 1, List.of()
                );

        ImpactFindingPersistenceService service = new ImpactFindingPersistenceService(
                snapshotRepository, findingRepository, signatureGenerator, objectMapper
        );
        var saved = service.persistApiCompatibilityFindings(
                ownerId, snapshot.getId(), "jdk21", "pom.xml", "FULL", apiResult
        );

        assertEquals(3, saved.size());
        assertTrue(saved.stream().anyMatch(f -> "API_COMPATIBILITY".equals(f.dimension())
                && "METHOD_REMOVED".equals(f.findingCode())
                && "CRITICAL".equals(f.riskCategory())));
        assertTrue(saved.stream().anyMatch(f -> "SOURCE_USAGE".equals(f.dimension())
                && "UNRESOLVED_REFERENCE".equals(f.findingCode())
                && "INSUFFICIENT_EVIDENCE".equals(f.riskCategory())));
        assertTrue(saved.stream().anyMatch(f -> "INSUFFICIENT_METADATA".equals(f.findingCode())
                && "UNKNOWN".equals(f.confidenceLevel())
                && "INSUFFICIENT_EVIDENCE".equals(f.riskCategory())));
    }

    private static ContextComparisonResponse contextComparison(
            String confidence,
            List<DependencyChangeResponse> changes,
            List<DiagnosticResponse> diagnostics
    ) {
        ModuleComparisonResponse mod = new ModuleComparisonResponse(
                "pom.xml",
                "com.example:app:1.0.0",
                "FULL".equals(confidence) ? "COMPLETE" : ("PARTIAL".equals(confidence) ? "PARTIAL" : "FAILED"),
                "FULL".equals(confidence) ? "COMPLETE" : ("PARTIAL".equals(confidence) ? "PARTIAL" : "FAILED"),
                confidence,
                !changes.isEmpty(),
                changes,
                diagnostics
        );
        return new ContextComparisonResponse(
                "jdk21",
                "21",
                null,
                Map.of(),
                Set.of(),
                Set.of(),
                "FULL".equals(confidence) ? "COMPLETE" : ("PARTIAL".equals(confidence) ? "PARTIAL" : "FAILED"),
                "FULL".equals(confidence) ? "COMPLETE" : ("PARTIAL".equals(confidence) ? "PARTIAL" : "FAILED"),
                confidence,
                !changes.isEmpty(),
                List.of(mod)
        );
    }
}
