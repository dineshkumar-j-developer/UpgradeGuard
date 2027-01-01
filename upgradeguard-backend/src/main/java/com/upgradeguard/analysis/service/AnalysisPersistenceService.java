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
import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService.ImpactFindingDto;
import com.upgradeguard.impact.persistence.ImpactFindingSummaryDto;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.validation.dto.ValidationResponse;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Persists and queries complete {@link AnalysisResponse} records using PostgreSQL
 * relational summary/child tables and selective JSONB payload storage.
 */
@Service
public class AnalysisPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisPersistenceService.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final AnalysisRunRepository repository;
    private final ObjectMapper objectMapper;
    private final ImpactFindingPersistenceService findingPersistenceService;
    private final DependencySnapshotRepository snapshotRepository;

    public AnalysisPersistenceService(AnalysisRunRepository repository, ObjectMapper objectMapper) {
        this(repository, objectMapper, null, null);
    }

    public AnalysisPersistenceService(
            AnalysisRunRepository repository,
            ObjectMapper objectMapper,
            ImpactFindingPersistenceService findingPersistenceService
    ) {
        this(repository, objectMapper, findingPersistenceService, null);
    }

    @Autowired
    public AnalysisPersistenceService(
            AnalysisRunRepository repository,
            ObjectMapper objectMapper,
            ImpactFindingPersistenceService findingPersistenceService,
            DependencySnapshotRepository snapshotRepository
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.findingPersistenceService = findingPersistenceService;
        this.snapshotRepository = snapshotRepository;
    }

    @Transactional
    public AnalysisRunEntity save(AnalysisResponse response) {
        return save(response, null, null, null);
    }

    @Transactional
    public AnalysisRunEntity save(
            AnalysisResponse response,
            UUID ownerUserId,
            UUID snapshotId,
            UUID upgradedSnapshotId
    ) {
        if (response == null) {
            throw new IllegalArgumentException("AnalysisResponse must not be null.");
        }

        // Validate snapshot associations & ownership BEFORE writing anything.
        ValidatedSnapshots validatedSnapshots = validateAndLoadSnapshots(ownerUserId, snapshotId, upgradedSnapshotId);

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
        entity.linkOwnershipAndSnapshots(ownerUserId, snapshotId, upgradedSnapshotId);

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

        AnalysisRunEntity saved;
        try {
            saved = repository.saveAndFlush(entity);
        } catch (DataAccessException e) {
            throw new AnalysisPersistenceException(
                    "Failed to persist analysis run " + response.analysisId() + ": " + e.getMessage(),
                    e
            );
        }

        // Keep bidirectional back-reference synchronized inside the same transaction.
        if (validatedSnapshots.original() != null) {
            validatedSnapshots.original().linkAnalysisRun(saved.getId());
            snapshotRepository.save(validatedSnapshots.original());
        }
        if (validatedSnapshots.upgraded() != null) {
            validatedSnapshots.upgraded().linkAnalysisRun(saved.getId());
            snapshotRepository.save(validatedSnapshots.upgraded());
        }

        // Persist impact findings in the same transaction so failures roll back atomically.
        persistFindingsIfEligible(response, ownerUserId, snapshotId);
        return saved;
    }

    private ValidatedSnapshots validateAndLoadSnapshots(
            UUID ownerUserId,
            UUID snapshotId,
            UUID upgradedSnapshotId
    ) {
        if (snapshotId == null && upgradedSnapshotId == null) {
            return new ValidatedSnapshots(null, null);
        }
        if (snapshotId == null) {
            throw new IllegalArgumentException(
                    "upgradedSnapshotId cannot be specified without an original snapshotId."
            );
        }
        if (ownerUserId == null) {
            throw new IllegalArgumentException(
                    "Authenticated ownerUserId is required to associate dependency snapshots with an analysis run."
            );
        }
        if (snapshotId.equals(upgradedSnapshotId)) {
            throw new IllegalArgumentException(
                    "Original snapshotId and upgradedSnapshotId must refer to distinct snapshots."
            );
        }
        if (snapshotRepository == null) {
            return new ValidatedSnapshots(null, null);
        }

        DependencySnapshotEntity original = snapshotRepository.findByIdAndOwnerUserId(snapshotId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Dependency snapshot not found: " + snapshotId));

        DependencySnapshotEntity upgraded = null;
        if (upgradedSnapshotId != null) {
            upgraded = snapshotRepository.findByIdAndOwnerUserId(upgradedSnapshotId, ownerUserId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Upgraded dependency snapshot not found: " + upgradedSnapshotId));
            if (!Objects.equals(original.getRepositoryId(), upgraded.getRepositoryId())) {
                throw new IllegalArgumentException(
                        "Original and upgraded snapshots must belong to the same repository."
                );
            }
        }
        return new ValidatedSnapshots(original, upgraded);
    }

    private record ValidatedSnapshots(
            DependencySnapshotEntity original,
            DependencySnapshotEntity upgraded
    ) {
    }

    private void persistFindingsIfEligible(AnalysisResponse response, UUID ownerUserId, UUID snapshotId) {
        if (findingPersistenceService == null) {
            return;
        }
        if (ownerUserId == null || snapshotId == null) {
            if (response.apiCompatibility() != null && !response.apiCompatibility().findings().isEmpty()) {
                log.debug("Skipping relational impact_findings persistence for analysis {}: ownerUserId or snapshotId not provided.",
                        response.analysisId());
            }
            return;
        }

        String primaryContextKey = "default";
        String completeness = "UNAVAILABLE";
        if (response.graphComparison() != null && !response.graphComparison().contexts().isEmpty()) {
            for (ContextComparisonResponse ctx : response.graphComparison().contexts()) {
                findingPersistenceService.persistContextImpactFindings(ownerUserId, snapshotId, ctx);
            }
            ContextComparisonResponse first = response.graphComparison().contexts().get(0);
            if (first.contextId() != null && !first.contextId().isBlank()) {
                primaryContextKey = first.contextId();
            }
            if (first.comparisonConfidence() != null && !first.comparisonConfidence().isBlank()) {
                completeness = first.comparisonConfidence();
            }
        }

        if (response.apiCompatibility() != null && !response.apiCompatibility().findings().isEmpty()) {
            findingPersistenceService.persistApiCompatibilityFindings(
                    ownerUserId,
                    snapshotId,
                    primaryContextKey,
                    "pom.xml",
                    completeness,
                    response.apiCompatibility()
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
    public AnalysisResponse getByAnalysisIdForOwner(UUID ownerUserId, String analysisId) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException("ownerUserId must not be null.");
        }
        if (analysisId == null || analysisId.isBlank()) {
            throw new IllegalArgumentException("analysisId must not be blank.");
        }
        AnalysisRunEntity entity = repository.findByAnalysisIdAndOwnerUserId(analysisId.trim(), ownerUserId)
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
    public List<ImpactFindingDto> getFindingsForOwner(
            UUID ownerUserId,
            String analysisId,
            String dimension,
            String riskCategory,
            String findingCode,
            String confidenceLevel
    ) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException("ownerUserId must not be null.");
        }
        if (analysisId == null || analysisId.isBlank()) {
            throw new IllegalArgumentException("analysisId must not be blank.");
        }
        AnalysisRunEntity entity = repository.findByAnalysisIdAndOwnerUserId(analysisId.trim(), ownerUserId)
                .orElseThrow(() -> new AnalysisNotFoundException(analysisId));
        if (entity.getSnapshotId() == null || findingPersistenceService == null) {
            return List.of();
        }
        List<ImpactFindingDto> all = findingPersistenceService.getFindings(ownerUserId, entity.getSnapshotId());
        return all.stream()
                .filter(f -> matchesFilter(f.dimension(), dimension))
                .filter(f -> matchesFilter(f.riskCategory(), riskCategory))
                .filter(f -> matchesFilter(f.findingCode(), findingCode))
                .filter(f -> matchesFilter(f.confidenceLevel(), confidenceLevel))
                .toList();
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
        return findHistoryInternal(null, repositoryUrl, riskCategory, fromDate, toDate, page, size, sortBy, direction);
    }

    @Transactional(readOnly = true)
    public AnalysisHistoryPageResponse findHistoryForOwner(
            UUID ownerUserId,
            String repositoryUrl,
            String riskCategory,
            Instant fromDate,
            Instant toDate,
            int page,
            int size,
            String sortBy,
            String direction
    ) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException("ownerUserId must not be null.");
        }
        return findHistoryInternal(ownerUserId, repositoryUrl, riskCategory, fromDate, toDate, page, size, sortBy, direction);
    }

    private AnalysisHistoryPageResponse findHistoryInternal(
            UUID ownerUserId,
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
            if (ownerUserId != null) {
                predicates.add(cb.equal(root.get("ownerUserId"), ownerUserId));
            }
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
        Map<UUID, ImpactFindingSummaryDto> summariesBySnapshot = Map.of();
        if (ownerUserId != null && findingPersistenceService != null) {
            List<UUID> snapshotIds = result.getContent().stream()
                    .map(AnalysisRunEntity::getSnapshotId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (!snapshotIds.isEmpty()) {
                summariesBySnapshot = findingPersistenceService.summarizeBySnapshotIds(ownerUserId, snapshotIds);
            }
        }

        final Map<UUID, ImpactFindingSummaryDto> finalSummaries = summariesBySnapshot;
        List<AnalysisSummaryItemResponse> items = result.getContent().stream()
                .map(e -> toSummaryItem(e, e.getSnapshotId() == null ? null : finalSummaries.get(e.getSnapshotId())))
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
    public void deleteByAnalysisIdForOwner(UUID ownerUserId, String analysisId) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException("ownerUserId must not be null.");
        }
        if (analysisId == null || analysisId.isBlank()) {
            throw new IllegalArgumentException("analysisId must not be blank.");
        }
        AnalysisRunEntity entity = repository.findByAnalysisIdAndOwnerUserId(analysisId.trim(), ownerUserId)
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

    private static boolean matchesFilter(String actual, String expected) {
        if (expected == null || expected.isBlank()) {
            return true;
        }
        return actual != null && actual.equalsIgnoreCase(expected.trim());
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

    private AnalysisSummaryItemResponse toSummaryItem(AnalysisRunEntity e, ImpactFindingSummaryDto findingSummary) {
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
                e.getCreatedAt(),
                e.getSnapshotId(),
                e.getUpgradedSnapshotId(),
                findingSummary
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
