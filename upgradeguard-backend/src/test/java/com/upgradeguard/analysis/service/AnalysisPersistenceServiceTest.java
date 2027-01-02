package com.upgradeguard.analysis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.analysis.dto.AnalysisHistoryPageResponse;
import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.AnalysisStageStatus;
import com.upgradeguard.analysis.dto.BuildContextSummaryResponse;
import com.upgradeguard.analysis.dto.StageExecutionRecord;
import com.upgradeguard.analysis.entity.AnalysisRunEntity;
import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.exception.AnalysisPersistenceException;
import com.upgradeguard.analysis.repository.AnalysisRunRepository;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import com.upgradeguard.impact.risk.dto.RiskCategory;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.upgrade.dto.UpgradeApplicationStatus;
import com.upgradeguard.upgrade.dto.VersionControlSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnalysisPersistenceServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldPersistAndDeserializeCompleteAnalysisResponseWithoutLosingDetails() {
        AnalysisRunRepository repo = mock(AnalysisRunRepository.class);
        when(repo.saveAndFlush(any(AnalysisRunEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AnalysisPersistenceService service = new AnalysisPersistenceService(repo, objectMapper);
        AnalysisResponse original = sampleAnalysis("an-100", "https://github.com/org/repo", RiskCategory.LOW, AnalysisOverallStatus.COMPLETED);

        java.util.UUID ownerId = java.util.UUID.randomUUID();
        AnalysisRunEntity saved = service.save(original, ownerId, null, null);

        assertEquals("an-100", saved.getAnalysisId());
        assertEquals("https://github.com/org/repo", saved.getRepositoryUrl());
        assertEquals("abc123", saved.getCommitSha());
        assertEquals("LOW", saved.getRiskCategory());
        assertEquals(5, saved.getRiskScore());
        assertEquals(1, saved.getUpgrades().size());
        assertEquals(1, saved.getStages().size());
        assertEquals(1, saved.getDiagnostics().size());

        when(repo.findByAnalysisIdAndOwnerUserId("an-100", ownerId)).thenReturn(Optional.of(saved));
        AnalysisResponse loaded = service.getByAnalysisIdForOwner(ownerId, "an-100");

        assertEquals(original.analysisId(), loaded.analysisId());
        assertEquals(original.overallStatus(), loaded.overallStatus());
        assertEquals(original.project().repositoryUrl(), loaded.project().repositoryUrl());
        assertEquals(original.riskAssessment().explanation(), loaded.riskAssessment().explanation());
        assertEquals(original.positiveEvidence(), loaded.positiveEvidence());
        assertEquals(original.stageExecutions(), loaded.stageExecutions());
    }

    @Test
    void shouldWrapDatabaseConstraintViolationInAnalysisPersistenceException() {
        AnalysisRunRepository repo = mock(AnalysisRunRepository.class);
        when(repo.saveAndFlush(any(AnalysisRunEntity.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint"));

        AnalysisPersistenceService service = new AnalysisPersistenceService(repo, objectMapper);
        AnalysisResponse response = sampleAnalysis("an-dup", "https://github.com/org/repo", RiskCategory.HIGH, AnalysisOverallStatus.PARTIALLY_COMPLETED);

        AnalysisPersistenceException ex = assertThrows(
                AnalysisPersistenceException.class,
                () -> service.save(response)
        );
        assertTrue(ex.getMessage().contains("an-dup"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldReturnPaginatedHistoryAndSupportDeleteAndNotFound() {
        AnalysisRunRepository repo = mock(AnalysisRunRepository.class);
        AnalysisPersistenceService service = new AnalysisPersistenceService(repo, objectMapper);

        AnalysisRunEntity entity = new AnalysisRunEntity(
                "an-1", "https://github.com/org/repo", "sha1", "COMPLETED",
                "LOW", 5, "HIGH", 2, 2, 0, 0, 1, 0, 0, 0, 0, "COMPLETED",
                "ok", "note", "{}"
        );
        when(repo.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(entity)));

        java.util.UUID ownerId = java.util.UUID.randomUUID();
        java.util.UUID otherUserId = java.util.UUID.randomUUID();
        AnalysisHistoryPageResponse page = service.findHistoryForOwner(
                ownerId,
                "https://github.com/org/repo", "LOW",
                Instant.parse("2026-01-01T00:00:00Z"), null,
                0, 10, "createdAt", "desc"
        );
        assertEquals(1, page.totalElements());
        assertEquals("an-1", page.content().get(0).analysisId());

        when(repo.findByAnalysisIdAndOwnerUserId("missing", ownerId)).thenReturn(Optional.empty());
        assertThrows(AnalysisNotFoundException.class, () -> service.getByAnalysisIdForOwner(ownerId, "missing"));
        assertThrows(AnalysisNotFoundException.class, () -> service.deleteByAnalysisIdForOwner(ownerId, "missing"));

        when(repo.findByAnalysisIdAndOwnerUserId("an-1", otherUserId)).thenReturn(Optional.empty());
        assertThrows(AnalysisNotFoundException.class, () -> service.getByAnalysisIdForOwner(otherUserId, "an-1"));
        assertThrows(AnalysisNotFoundException.class, () -> service.deleteByAnalysisIdForOwner(otherUserId, "an-1"));

        when(repo.findByAnalysisIdAndOwnerUserId("an-1", ownerId)).thenReturn(Optional.of(entity));
        service.deleteByAnalysisIdForOwner(ownerId, "an-1");
        ArgumentCaptor<AnalysisRunEntity> deleted = ArgumentCaptor.forClass(AnalysisRunEntity.class);
        verify(repo).delete(deleted.capture());
        assertEquals("an-1", deleted.getValue().getAnalysisId());
    }

    private AnalysisResponse sampleAnalysis(
            String id, String repoUrl, RiskCategory category, AnalysisOverallStatus status
    ) {
        UpgradeRiskAssessment risk = new UpgradeRiskAssessment(
                new ProjectInfoResponse(repoUrl, "abc123"),
                category, 5, ConfidenceLevel.HIGH,
                1, 1, 0, 0,
                List.of(), List.of("Passed"), List.of(), List.of(), List.of(),
                List.of(), List.of(), "Risk explanation", null
        );
        return new AnalysisResponse(
                id, status,
                new ProjectInfoResponse(repoUrl, "abc123"),
                List.of(new AppliedUpgradeResponse(
                        "com.test", "lib", "2.0", UpgradeApplicationStatus.APPLIED,
                        "1.0", "2.0", VersionControlSource.DIRECT_DEPENDENCY,
                        "pom.xml", null, null, "Updated", List.of()
                )),
                new BuildContextSummaryResponse(1, 32, false, List.of("ctx-1")),
                null, null, null, null, risk,
                List.of("Passed"), List.of(), List.of(),
                List.of(new StageExecutionRecord("DISCOVERY", AnalysisStageStatus.SUCCEEDED, 5, "ok")),
                List.of(new DiagnosticResponse("pom.xml", "INFO", "note")),
                null
        );
    }
}
