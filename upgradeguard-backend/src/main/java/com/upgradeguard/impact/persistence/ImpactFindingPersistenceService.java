package com.upgradeguard.impact.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import com.upgradeguard.impact.risk.dto.RiskCategory;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import com.upgradeguard.impact.signature.dto.ModuleImpactSignature;
import com.upgradeguard.impact.signature.service.ImpactSignatureGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Persists deterministic SHA-256 impact signatures and module-level graph-change findings
 * aligned with ADR-009 confidence semantics. Never collapses UNAVAILABLE/UNKNOWN evidence
 * into LOW risk.
 */
@Service
public class ImpactFindingPersistenceService {

    private static final String DIMENSION_GRAPH_CHANGE = "GRAPH_CHANGE";

    private static final Comparator<ImpactFindingEntity> FINDING_ORDER =
            Comparator.comparing(ImpactFindingEntity::getModuleSourceFile, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(ImpactFindingEntity::getContextKey, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(ImpactFindingEntity::getDimension, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(ImpactFindingEntity::getFindingCode, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(ImpactFindingEntity::getSignatureHash, Comparator.nullsFirst(String::compareTo));

    private final DependencySnapshotRepository snapshotRepository;
    private final ImpactFindingRepository findingRepository;
    private final ImpactSignatureGenerator signatureGenerator;
    private final ObjectMapper objectMapper;

    public ImpactFindingPersistenceService(
            DependencySnapshotRepository snapshotRepository,
            ImpactFindingRepository findingRepository,
            ImpactSignatureGenerator signatureGenerator,
            ObjectMapper objectMapper
    ) {
        this.snapshotRepository = snapshotRepository;
        this.findingRepository = findingRepository;
        this.signatureGenerator = signatureGenerator;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<ImpactFindingDto> getFindings(UUID ownerUserId, UUID snapshotId) {
        DependencySnapshotEntity snapshot = requireOwnedSnapshot(ownerUserId, snapshotId);
        return findingRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscContextKeyAscDimensionAscFindingCodeAscSignatureHashAsc(
                        snapshot.getId(),
                        ownerUserId
                )
                .stream()
                .map(ImpactFindingPersistenceService::toDto)
                .toList();
    }

    @Transactional
    public List<ImpactFindingDto> persistContextImpactFindings(
            UUID ownerUserId,
            UUID snapshotId,
            ContextComparisonResponse comparison
    ) {
        if (comparison == null) {
            throw new IllegalArgumentException("Context comparison is required.");
        }
        DependencySnapshotEntity snapshot = requireOwnedSnapshot(ownerUserId, snapshotId);
        ImpactSignature contextSignature = signatureGenerator.generateForContext(comparison);

        Map<String, ModuleComparisonResponse> moduleCompByKey = new HashMap<>();
        for (ModuleComparisonResponse mod : comparison.moduleComparisons()) {
            moduleCompByKey.put(moduleKey(mod.sourceFile(), mod.module()), mod);
        }

        List<ImpactFindingEntity> findings = new ArrayList<>();
        Set<String> seenIdentities = new HashSet<>();

        for (ModuleImpactSignature modSig : contextSignature.moduleSignatures()) {
            String sourceFile = nullSafe(modSig.sourceFile());
            String contextKey = nullSafe(comparison.contextId());
            String completeness = normalizeCompleteness(modSig.confidence());

            ModuleComparisonResponse modComp = moduleCompByKey.get(moduleKey(modSig.sourceFile(), modSig.module()));
            boolean hasNewlyUnresolved = modComp != null && modComp.changes().stream()
                    .anyMatch(c -> c.changeType() == DependencyChangeType.NEWLY_UNRESOLVED);
            boolean hasChanges = modSig.hasChanges();

            ConfidenceLevel confidence = mapConfidence(completeness, hasNewlyUnresolved);
            RiskCategory risk = mapRisk(completeness, hasChanges, hasNewlyUnresolved);
            String findingCode = resolveFindingCode(completeness, hasChanges, hasNewlyUnresolved);

            List<String> diagnostics = new ArrayList<>();
            if (modComp != null && modComp.diagnostics() != null) {
                modComp.diagnostics().stream()
                        .filter(Objects::nonNull)
                        .map(d -> d.severity() + ": " + d.message())
                        .sorted()
                        .forEach(diagnostics::add);
            }
            if ("UNAVAILABLE".equals(completeness)) {
                diagnostics.add("Graph completeness is UNAVAILABLE; compatibility cannot be verified (confidence=UNKNOWN).");
            } else if ("PARTIAL".equals(completeness)) {
                diagnostics.add("Graph completeness is PARTIAL; some dependencies could not be verified.");
            }

            String summary = buildSummary(sourceFile, completeness, risk, confidence, modSig.changeCount());
            String identity = sourceFile + "|" + contextKey + "|" + DIMENSION_GRAPH_CHANGE + "|" + findingCode + "|" + modSig.signatureHash();
            if (!seenIdentities.add(identity)) {
                continue;
            }

            findings.add(new ImpactFindingEntity(
                    snapshot.getId(),
                    snapshot.getRepositoryId(),
                    ownerUserId,
                    sourceFile,
                    contextKey,
                    DIMENSION_GRAPH_CHANGE,
                    findingCode,
                    risk.name(),
                    confidence.name(),
                    completeness,
                    modSig.algorithm(),
                    modSig.signatureHash(),
                    summary,
                    toJson(diagnostics)
            ));
        }

        findings.sort(FINDING_ORDER);
        findingRepository.deleteBySnapshotIdAndOwnerUserId(snapshot.getId(), ownerUserId);
        findingRepository.flush();

        List<ImpactFindingEntity> saved = findings.isEmpty()
                ? List.of()
                : findingRepository.saveAll(findings);

        return saved.stream()
                .sorted(FINDING_ORDER)
                .map(ImpactFindingPersistenceService::toDto)
                .toList();
    }

    static ConfidenceLevel mapConfidence(String completeness, boolean hasNewlyUnresolved) {
        return switch (normalizeCompleteness(completeness)) {
            case "FULL" -> ConfidenceLevel.HIGH;
            case "PARTIAL" -> hasNewlyUnresolved ? ConfidenceLevel.LOW : ConfidenceLevel.MEDIUM;
            default -> ConfidenceLevel.UNKNOWN;
        };
    }

    static RiskCategory mapRisk(String completeness, boolean hasChanges, boolean hasNewlyUnresolved) {
        String normalized = normalizeCompleteness(completeness);
        if ("UNAVAILABLE".equals(normalized)) {
            return RiskCategory.INSUFFICIENT_EVIDENCE;
        }
        if (hasNewlyUnresolved) {
            return RiskCategory.CRITICAL;
        }
        if ("PARTIAL".equals(normalized)) {
            return RiskCategory.INSUFFICIENT_EVIDENCE;
        }
        return hasChanges ? RiskCategory.MEDIUM : RiskCategory.LOW;
    }

    private static String resolveFindingCode(String completeness, boolean hasChanges, boolean hasNewlyUnresolved) {
        if ("UNAVAILABLE".equals(completeness)) {
            return "GRAPH_UNAVAILABLE";
        }
        if (hasNewlyUnresolved) {
            return "NEWLY_UNRESOLVED_DEPENDENCY";
        }
        if ("PARTIAL".equals(completeness)) {
            return "GRAPH_PARTIAL";
        }
        return hasChanges ? "STRUCTURAL_CHANGE_DETECTED" : "NO_STRUCTURAL_CHANGE";
    }

    private static String buildSummary(
            String sourceFile,
            String completeness,
            RiskCategory risk,
            ConfidenceLevel confidence,
            int entryCount
    ) {
        return "Module " + sourceFile
                + " graph completeness=" + completeness
                + ", risk=" + risk.name()
                + ", confidence=" + confidence.name()
                + ", signatureEntries=" + entryCount + ".";
    }

    private static String normalizeCompleteness(String raw) {
        if (raw == null) {
            return "UNAVAILABLE";
        }
        return switch (raw) {
            case "FULL", "PARTIAL", "UNAVAILABLE" -> raw;
            default -> "UNAVAILABLE";
        };
    }

    private static String moduleKey(String sourceFile, String module) {
        return nullSafe(sourceFile) + "|" + nullSafe(module);
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private DependencySnapshotEntity requireOwnedSnapshot(UUID ownerUserId, UUID snapshotId) {
        return snapshotRepository.findByIdAndOwnerUserId(snapshotId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Dependency snapshot not found: " + snapshotId));
    }

    private String toJson(List<String> diagnostics) {
        try {
            return objectMapper.writeValueAsString(diagnostics);
        } catch (JsonProcessingException e) {
            return "[]";
        }
    }

    private static ImpactFindingDto toDto(ImpactFindingEntity entity) {
        return new ImpactFindingDto(
                entity.getId(),
                entity.getSnapshotId(),
                entity.getModuleSourceFile(),
                entity.getContextKey(),
                entity.getDimension(),
                entity.getFindingCode(),
                entity.getRiskCategory(),
                entity.getConfidenceLevel(),
                entity.getGraphCompleteness(),
                entity.getSignatureAlgorithm(),
                entity.getSignatureHash(),
                entity.getSummary(),
                entity.getDiagnosticsJson()
        );
    }

    public record ImpactFindingDto(
            UUID id,
            UUID snapshotId,
            String moduleSourceFile,
            String contextKey,
            String dimension,
            String findingCode,
            String riskCategory,
            String confidenceLevel,
            String graphCompleteness,
            String signatureAlgorithm,
            String signatureHash,
            String summary,
            String diagnosticsJson
    ) {
    }
}
