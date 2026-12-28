package com.upgradeguard.analysis.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.analysis.dto.AnalysisHistoryPageResponse;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.AnalysisSummaryItemResponse;
import com.upgradeguard.analysis.dto.StageExecutionRecord;
import com.upgradeguard.analysis.entity.AnalysisDiagnosticEntity;
import com.upgradeguard.analysis.entity.AnalysisRunEntity;
import com.upgradeguard.analysis.entity.AnalysisStageExecutionEntity;
import com.upgradeguard.analysis.entity.AnalysisUpgradeProposalEntity;
import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.exception.AnalysisPersistenceException;
import com.upgradeguard.analysis.repository.AnalysisRunRepository;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.validation.dto.ValidationResponse;
import jakarta.persistence.criteria.Predicate;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Persists and queries complete {@link AnalysisResponse} records using PostgreSQL
 * relational summary/child tables and selective JSONB payload storage.
 */
@Service
public class AnalysisPersistenceService {

    private static final int MAX_PAGE_SIZE = 100;

    private final AnalysisRunRepository repository;
    private final ObjectMapper objectMapper;

    public AnalysisPersistenceService(AnalysisRunRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public AnalysisRunEntity save(AnalysisResponse response) {
        if (response == null) {
            throw new IllegalArgumentException("AnalysisResponse must not be null.");
        }

        String jsonPayload;
        try {
            jsonPayload = objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new AnalysisPersistenceException(
                    "Failed to serialize analysis result " + response.analysisId() + " to JSONB.",
                    e
            );
        }

        UpgradeRiskAssessment risk = response.riskAssessment();
        ValidationResponse val = response.validation();

        AnalysisRunEntity entity = new AnalysisRunEntity(
                response.analysisId(),
                response.project() == null ? null : response.project().repositoryUrl(),
                response.project() == null ? null : response.project().commitSha(),
                response.overallStatus() == null ? "UNKNOWN" : response.overallStatus().name(),
                risk == null || risk.riskCategory() == null ? null : risk.riskCategory().name(),
                risk == null ? null : risk.score(),
                risk == null || risk.confidence() == null ? null : risk.confidence().name(),
                risk == null ? 0 : risk.totalContexts(),
                risk == null ? 0 : risk.validatedContexts(),
                risk == null ? 0 : risk.unverifiedContexts(),
                risk == null ? 0 : risk.highOrCriticalContexts(),
                val == null || val.summary() == null ? 0 : val.summary().passedRepresentatives(),
                val == null || val.summary() == null ? 0 : val.summary().regressionCount(),
                val == null || val.summary() == null ? 0 : val.summary().inconclusiveCount(),
                val == null || val.summary() == null ? 0 : val.summary().infrastructureFailureCount(),
                val == null || val.summary() == null ? 0 : val.summary().timedOutCount(),
                val == null ? null : val.overallStatus(),
                risk == null ? null : risk.explanation(),
                response.compatibilityNote(),
                jsonPayload
        );

        for (AppliedUpgradeResponse u : response.upgrades()) {
            entity.addUpgrade(new AnalysisUpgradeProposalEntity(
                    u.groupId(),
                    u.artifactId(),
                    u.targetVersion(),
                    u.previousVersion(),
                    u.updatedVersion(),
                    u.status() == null ? "UNKNOWN" : u.status().name(),
                    u.controlSource() == null ? null : u.controlSource().name(),
                    u.sourceFile(),
                    u.profileId(),
                    u.propertyName(),
                    u.message()
            ));
        }

        for (StageExecutionRecord stage : response.stageExecutions()) {
            entity.addStage(new AnalysisStageExecutionEntity(
                    stage.stage(),
                    stage.status() == null ? "UNKNOWN" : stage.status().name(),
                    stage.durationMs(),
                    stage.detail()
            ));
        }

        for (DiagnosticResponse d : response.diagnostics()) {
            entity.addDiagnostic(new AnalysisDiagnosticEntity(
                    d.sourceFile(),
                    d.severity() == null ? "INFO" : d.severity(),
                    d.message() == null ? "" : d.message()
            ));
        }

        try {
            return repository.saveAndFlush(entity);
        } catch (DataAccessException e) {
            throw new AnalysisPersistenceException(
                    "Failed to persist analysis run " + response.analysisId() + ": " + e.getMessage(),
                    e
            );
        }
    }

    @Transactional(readOnly = true)
    public AnalysisResponse getByAnalysisId(String analysisId) {
        if (analysisId == null || analysisId.isBlank()) {
            throw new IllegalArgumentException("analysisId must not be blank.");
        }
        AnalysisRunEntity entity = repository.findByAnalysisId(analysisId.trim())
                .orElseThrow(() -> new AnalysisNotFoundException(analysisId));
        try {
            return objectMapper.readValue(entity.getFullResultJson(), AnalysisResponse.class);
        } catch (JsonProcessingException e) {
            throw new AnalysisPersistenceException(
                    "Failed to deserialize stored analysis result " + analysisId + ".",
                    e
            );
        }
    }

    @Transactional(readOnly = true)
    public AnalysisHistoryPageResponse findHistory(
            String repositoryUrl,
            String riskCategory,
            Instant fromDate,
            Instant toDate,
            int page,
            int size,
            String sortBy,
            String direction
    ) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be >= 0.");
        }
        int safeSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        String safeSortProperty = resolveSortProperty(sortBy);
        Sort.Direction sortDir = "asc".equalsIgnoreCase(direction) ? Sort.Direction.ASC : Sort.Direction.DESC;
        Pageable pageable = PageRequest.of(page, safeSize, Sort.by(sortDir, safeSortProperty));

        Specification<AnalysisRunEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (repositoryUrl != null && !repositoryUrl.isBlank()) {
                predicates.add(cb.equal(root.get("repositoryUrl"), repositoryUrl.trim()));
            }
            if (riskCategory != null && !riskCategory.isBlank()) {
                predicates.add(cb.equal(root.get("riskCategory"), riskCategory.trim().toUpperCase()));
            }
            if (fromDate != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), fromDate));
            }
            if (toDate != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), toDate));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<AnalysisRunEntity> result = repository.findAll(spec, pageable);
        List<AnalysisSummaryItemResponse> items = result.getContent().stream()
                .map(this::toSummaryItem)
                .toList();

        return new AnalysisHistoryPageResponse(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional
    public void deleteByAnalysisId(String analysisId) {
        if (analysisId == null || analysisId.isBlank()) {
            throw new IllegalArgumentException("analysisId must not be blank.");
        }
        AnalysisRunEntity entity = repository.findByAnalysisId(analysisId.trim())
                .orElseThrow(() -> new AnalysisNotFoundException(analysisId));
        try {
            repository.delete(entity);
            repository.flush();
        } catch (DataAccessException e) {
            throw new AnalysisPersistenceException(
                    "Failed to delete analysis run " + analysisId + ": " + e.getMessage(),
                    e
            );
        }
    }

    private AnalysisSummaryItemResponse toSummaryItem(AnalysisRunEntity e) {
        return new AnalysisSummaryItemResponse(
                e.getAnalysisId(),
                e.getRepositoryUrl(),
                e.getCommitSha(),
                e.getOverallStatus(),
                e.getRiskCategory(),
                e.getRiskScore(),
                e.getConfidenceLevel(),
                e.getTotalContexts(),
                e.getValidatedContexts(),
                e.getUnverifiedContexts(),
                e.getHighOrCriticalContexts(),
                e.getPassedRepresentatives(),
                e.getRegressionCount(),
                e.getValidationOverallStatus(),
                e.getCreatedAt()
        );
    }

    private String resolveSortProperty(String sortBy) {
        if (sortBy == null || sortBy.isBlank()) {
            return "createdAt";
        }
        return switch (sortBy) {
            case "createdAt", "riskScore", "riskCategory", "overallStatus", "repositoryUrl" -> sortBy;
            default -> "createdAt";
        };
    }
}
