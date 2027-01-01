package com.upgradeguard.analysis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.analysis.controller.AnalysisFindingsV1Controller;
import com.upgradeguard.analysis.dto.AnalysisHistoryPageResponse;
import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.BuildContextSummaryResponse;
import com.upgradeguard.analysis.entity.AnalysisRunEntity;
import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.repository.AnalysisRunRepository;
import com.upgradeguard.common.exception.GlobalExceptionHandler;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding;
import com.upgradeguard.impact.analyzer.dto.ApiFindingType;
import com.upgradeguard.impact.analyzer.dto.CompatibilityStatus;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.dto.GraphComparisonSummaryResponse;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService.ImpactFindingDto;
import com.upgradeguard.impact.persistence.ImpactFindingSummaryDto;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import com.upgradeguard.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AnalysisPersistenceAndFindingsTest {

    @Mock
    private AnalysisRunRepository runRepository;

    @Mock
    private ImpactFindingPersistenceService findingPersistenceService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldPersistGraphAndApiFindingsAutomaticallyWhenOwnerAndSnapshotProvided() {
        UUID ownerId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        UUID upgradedSnapshotId = UUID.randomUUID();

        when(runRepository.saveAndFlush(any(AnalysisRunEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        AnalysisPersistenceService service = new AnalysisPersistenceService(
                runRepository, objectMapper, findingPersistenceService
        );

        AnalysisResponse response = sampleAnalysisResponse("an-auto-1");
        AnalysisRunEntity saved = service.save(response, ownerId, snapshotId, upgradedSnapshotId);

        assertEquals(ownerId, saved.getOwnerUserId());
        assertEquals(snapshotId, saved.getSnapshotId());
        assertEquals(upgradedSnapshotId, saved.getUpgradedSnapshotId());

        verify(findingPersistenceService).persistContextImpactFindings(eq(ownerId), eq(snapshotId), any());
        verify(findingPersistenceService).persistApiCompatibilityFindings(
                eq(ownerId), eq(snapshotId), eq("ctx-1"), eq("pom.xml"), eq("FULL"), eq(response.apiCompatibility())
        );
    }

    @Test
    void shouldSkipRelationalFindingsWhenSnapshotIdMissingWithoutFailing() {
        when(runRepository.saveAndFlush(any(AnalysisRunEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        AnalysisPersistenceService service = new AnalysisPersistenceService(
                runRepository, objectMapper, findingPersistenceService
        );
        service.save(sampleAnalysisResponse("an-nosnap"), UUID.randomUUID(), null, null);

        verify(findingPersistenceService, never()).persistApiCompatibilityFindings(any(), any(), any(), any(), any(), any());
        verify(findingPersistenceService, never()).persistContextImpactFindings(any(), any(), any());
    }

    @Test
    void shouldEnforceOwnershipOnDetailFindingsAndDelete() throws Exception {
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();

        AnalysisResponse resp = sampleAnalysisResponse("an-owned-1");
        AnalysisRunEntity entity = new AnalysisRunEntity(
                "an-owned-1", "https://github.com/org/repo", "sha1", "COMPLETED",
                "HIGH", 35, "HIGH", 1, 1, 0, 1, 1, 0, 0, 0, 0, "COMPLETED",
                "explanation", "note", objectMapper.writeValueAsString(resp)
        );
        entity.linkOwnershipAndSnapshots(ownerA, snapshotId, null);

        when(runRepository.findByAnalysisIdAndOwnerUserId("an-owned-1", ownerA)).thenReturn(Optional.of(entity));
        when(runRepository.findByAnalysisIdAndOwnerUserId("an-owned-1", ownerB)).thenReturn(Optional.empty());

        ImpactFindingDto apiFinding = new ImpactFindingDto(
                UUID.randomUUID(), snapshotId, "src/main/java/App.java", "ctx-1",
                "API_COMPATIBILITY", "METHOD_REMOVED", "CRITICAL", "HIGH", "FULL",
                "SHA-256", "a".repeat(64), "Method removed", "[]"
        );
        ImpactFindingDto sourceFinding = new ImpactFindingDto(
                UUID.randomUUID(), snapshotId, "src/main/java/App.java", "ctx-1",
                "SOURCE_USAGE", "UNRESOLVED_REFERENCE", "INSUFFICIENT_EVIDENCE", "LOW", "FULL",
                "SHA-256", "b".repeat(64), "Unresolved import", "[]"
        );
        when(findingPersistenceService.getFindings(ownerA, snapshotId))
                .thenReturn(List.of(apiFinding, sourceFinding));

        AnalysisPersistenceService service = new AnalysisPersistenceService(
                runRepository, objectMapper, findingPersistenceService
        );

        // Owner A succeeds and filtering works.
        assertEquals("an-owned-1", service.getByAnalysisIdForOwner(ownerA, "an-owned-1").analysisId());
        List<ImpactFindingDto> filtered = service.getFindingsForOwner(
                ownerA, "an-owned-1", "API_COMPATIBILITY", "CRITICAL", null, "HIGH"
        );
        assertEquals(1, filtered.size());
        assertEquals("METHOD_REMOVED", filtered.get(0).findingCode());

        // Owner B is blocked with AnalysisNotFoundException (no data leakage).
        assertThrows(AnalysisNotFoundException.class, () -> service.getByAnalysisIdForOwner(ownerB, "an-owned-1"));
        assertThrows(AnalysisNotFoundException.class,
                () -> service.getFindingsForOwner(ownerB, "an-owned-1", null, null, null, null));
        assertThrows(AnalysisNotFoundException.class, () -> service.deleteByAnalysisIdForOwner(ownerB, "an-owned-1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldAttachLightweightFindingSummariesToOwnerHistory() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        AnalysisRunEntity entity = new AnalysisRunEntity(
                "an-hist-1", "https://github.com/org/repo", "sha1", "COMPLETED",
                "HIGH", 35, "HIGH", 1, 1, 0, 1, 1, 0, 0, 0, 0, "COMPLETED",
                "explanation", "note", objectMapper.writeValueAsString(sampleAnalysisResponse("an-hist-1"))
        );
        entity.linkOwnershipAndSnapshots(ownerId, snapshotId, null);

        when(runRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(entity)));
        when(findingPersistenceService.summarizeBySnapshotIds(eq(ownerId), eq(List.of(snapshotId))))
                .thenReturn(Map.of(snapshotId, new ImpactFindingSummaryDto(4, 1, 2, 1, 1, 0, 1, 0)));

        AnalysisPersistenceService service = new AnalysisPersistenceService(
                runRepository, objectMapper, findingPersistenceService
        );
        AnalysisHistoryPageResponse page = service.findHistoryForOwner(
                ownerId, null, null, null, null, 0, 20, "createdAt", "desc"
        );

        assertEquals(1, page.totalElements());
        assertEquals(snapshotId, page.content().get(0).snapshotId());
        assertNotNull(page.content().get(0).findingSummary());
        assertEquals(4, page.content().get(0).findingSummary().totalFindings());
        assertEquals(1, page.content().get(0).findingSummary().confirmedBreakingCount());
        verify(findingPersistenceService, never()).getFindings(any(), any());
    }

    @Test
    void shouldExposeFindingsViaV1ControllerEnvelope() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        AuthenticatedUser principal = new AuthenticatedUser(ownerId, "user@upgradeguard.dev", "hash", "Test User", "USER", true);

        AnalysisPersistenceService mockService = org.mockito.Mockito.mock(AnalysisPersistenceService.class);
        ImpactFindingDto dto = new ImpactFindingDto(
                UUID.randomUUID(), snapshotId, "src/main/java/App.java", "ctx-1",
                "API_COMPATIBILITY", "METHOD_REMOVED", "CRITICAL", "HIGH", "FULL",
                "SHA-256", "a".repeat(64), "Method removed", "[]"
        );
        when(mockService.getFindingsForOwner(ownerId, "an-1", "API_COMPATIBILITY", null, null, null))
                .thenReturn(List.of(dto));

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new AnalysisFindingsV1Controller(mockService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver())
                .build();

        org.springframework.security.core.context.SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        try {
            mockMvc.perform(get("/api/v1/analyses/an-1/findings")
                            .param("dimension", "API_COMPATIBILITY"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].dimension").value("API_COMPATIBILITY"))
                    .andExpect(jsonPath("$.data[0].findingCode").value("METHOD_REMOVED"));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void shouldValidateSnapshotsSynchronizeBackReferenceAndRejectInvalidAssociations() {
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        UUID repo1 = UUID.randomUUID();
        UUID repo2 = UUID.randomUUID();

        com.upgradeguard.dependency.persistence.DependencySnapshotRepository snapshotRepo =
                org.mockito.Mockito.mock(com.upgradeguard.dependency.persistence.DependencySnapshotRepository.class);
        com.upgradeguard.dependency.persistence.DependencySnapshotEntity origSnap =
                new com.upgradeguard.dependency.persistence.DependencySnapshotEntity(
                        repo1, ownerA, null, "sha-orig", "jdk21", "COMPLETED", true, "[]"
                );
        com.upgradeguard.dependency.persistence.DependencySnapshotEntity upgSnap =
                new com.upgradeguard.dependency.persistence.DependencySnapshotEntity(
                        repo1, ownerA, null, "sha-upg", "jdk21", "COMPLETED", true, "[]"
                );
        com.upgradeguard.dependency.persistence.DependencySnapshotEntity otherRepoSnap =
                new com.upgradeguard.dependency.persistence.DependencySnapshotEntity(
                        repo2, ownerA, null, "sha-other", "jdk21", "COMPLETED", true, "[]"
                );

        when(snapshotRepo.findByIdAndOwnerUserId(origSnap.getId(), ownerA)).thenReturn(Optional.of(origSnap));
        when(snapshotRepo.findByIdAndOwnerUserId(upgSnap.getId(), ownerA)).thenReturn(Optional.of(upgSnap));
        when(snapshotRepo.findByIdAndOwnerUserId(otherRepoSnap.getId(), ownerA)).thenReturn(Optional.of(otherRepoSnap));
        when(snapshotRepo.findByIdAndOwnerUserId(origSnap.getId(), ownerB)).thenReturn(Optional.empty());
        when(runRepository.saveAndFlush(any(AnalysisRunEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AnalysisPersistenceService service = new AnalysisPersistenceService(
                runRepository, objectMapper, findingPersistenceService, snapshotRepo
        );

        AnalysisResponse resp = sampleAnalysisResponse("an-sync-1");

        // Reject upgraded without original
        assertThrows(IllegalArgumentException.class,
                () -> service.save(resp, ownerA, null, upgSnap.getId()));
        // Reject identical original and upgraded
        assertThrows(IllegalArgumentException.class,
                () -> service.save(resp, ownerA, origSnap.getId(), origSnap.getId()));
        // Reject unauthenticated snapshot association
        assertThrows(IllegalArgumentException.class,
                () -> service.save(resp, null, origSnap.getId(), null));
        // Reject cross-user snapshot association
        assertThrows(com.upgradeguard.common.exception.ResourceNotFoundException.class,
                () -> service.save(resp, ownerB, origSnap.getId(), null));
        // Reject cross-repository snapshot mismatch
        assertThrows(IllegalArgumentException.class,
                () -> service.save(resp, ownerA, origSnap.getId(), otherRepoSnap.getId()));

        // Valid original + upgraded syncs back-references on both snapshots
        AnalysisRunEntity saved = service.save(resp, ownerA, origSnap.getId(), upgSnap.getId());
        assertEquals(origSnap.getId(), saved.getSnapshotId());
        assertEquals(upgSnap.getId(), saved.getUpgradedSnapshotId());
        assertEquals(saved.getId(), origSnap.getAnalysisRunId());
        assertEquals(saved.getId(), upgSnap.getAnalysisRunId());
        verify(snapshotRepo).save(origSnap);
        verify(snapshotRepo).save(upgSnap);
    }

    private AnalysisResponse sampleAnalysisResponse(String analysisId) {
        ContextComparisonResponse ctx = new ContextComparisonResponse(
                "ctx-1", "21", null, Map.of(), Set.of(), Set.of(),
                "COMPLETE", "COMPLETE", "FULL", true, List.of()
        );
        GraphComparisonResponse cmp = new GraphComparisonResponse(
                new ProjectInfoResponse("https://github.com/org/repo", "sha1"), "SIMULATED",
                new GraphComparisonSummaryResponse(1, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                List.of(), List.of(ctx), List.of(), null
        );
        ApiCompatibilityFinding finding = new ApiCompatibilityFinding(
                "api-1", ApiFindingType.METHOD_REMOVED, "com.example", "lib", "1.0", "2.0",
                "com.example.Client", "old(1 args)", "src/main/java/App.java", 10,
                CompatibilityStatus.CONFIRMED_BREAKING_CHANGE, ConfidenceLevel.HIGH,
                "Method removed", List.of(), "c".repeat(64)
        );
        ApiCompatibilityAnalysisResult apiResult = new ApiCompatibilityAnalysisResult(
                "COMPLETED", 1, 1, List.of(finding), 1, 0, 0, 0, 0, List.of()
        );
        return new AnalysisResponse(
                analysisId, AnalysisOverallStatus.COMPLETED,
                new ProjectInfoResponse("https://github.com/org/repo", "sha1"),
                List.of(), new BuildContextSummaryResponse(1, 32, false, List.of("ctx-1")),
                cmp, null, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of(), null, apiResult
        );
    }
}
