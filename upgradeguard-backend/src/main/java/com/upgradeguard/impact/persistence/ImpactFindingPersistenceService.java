package com.upgradeguard.impact.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.impact.analyzer.ImpactMapper;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding;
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
    private final ImpactMapper impactMapper;

    public ImpactFindingPersistenceService(
            DependencySnapshotRepository snapshotRepository,
            ImpactFindingRepository findingRepository,
            ImpactSignatureGenerator signatureGenerator,
            ObjectMapper objectMapper
    ) {
        this(snapshotRepository, findingRepository, signatureGenerator, objectMapper, new ImpactMapper());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ImpactFindingPersistenceService(
            DependencySnapshotRepository snapshotRepository,
            ImpactFindingRepository findingRepository,
            ImpactSignatureGenerator signatureGenerator,
            ObjectMapper objectMapper,
            ImpactMapper impactMapper
    ) {
        this.snapshotRepository = snapshotRepository;
        this.findingRepository = findingRepository;
        this.signatureGenerator = signatureGenerator;
        this.objectMapper = objectMapper;
        this.impactMapper = impactMapper == null ? new ImpactMapper() : impactMapper;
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

    /**
     * Lightweight SQL aggregation for analysis history views; never loads full finding rows.
     */
    @Transactional(readOnly = true)
    public Map<UUID, ImpactFindingSummaryDto> summarizeBySnapshotIds(
            UUID ownerUserId,
            Collection<UUID> snapshotIds
    ) {
        if (ownerUserId == null || snapshotIds == null || snapshotIds.isEmpty()) {
            return Map.of();
        }
        List<ImpactFindingRepository.ImpactFindingAggregateRow> rows =
                findingRepository.summarizeBySnapshotIdsAndOwnerUserId(snapshotIds, ownerUserId);

        Map<UUID, long[]> accum = new LinkedHashMap<>();
        // [0]=total, [1]=graph, [2]=api, [3]=source, [4]=confirmedBreak, [5]=potentialBreak, [6]=unresolved, [7]=insufficient
        for (ImpactFindingRepository.ImpactFindingAggregateRow row : rows) {
            long[] counts = accum.computeIfAbsent(row.getSnapshotId(), k -> new long[8]);
            long c = row.getFindingCount();
            counts[0] += c;
            String dim = nullSafe(row.getDimension());
            switch (dim) {
                case "GRAPH_CHANGE" -> counts[1] += c;
                case "API_COMPATIBILITY" -> counts[2] += c;
                case "SOURCE_USAGE" -> counts[3] += c;
                default -> {
                }
            }
            String risk = nullSafe(row.getRiskCategory());
            String code = nullSafe(row.getFindingCode());
            if ("API_COMPATIBILITY".equals(dim)) {
                if ("CRITICAL".equals(risk)) {
                    counts[4] += c;
                } else if ("HIGH".equals(risk)) {
                    counts[5] += c;
                } else if ("INSUFFICIENT_METADATA".equals(code) || "INSUFFICIENT_EVIDENCE".equals(risk)) {
                    counts[7] += c;
                }
            } else if ("SOURCE_USAGE".equals(dim)) {
                counts[6] += c;
            } else if ("INSUFFICIENT_EVIDENCE".equals(risk)) {
                counts[7] += c;
            }
        }

        Map<UUID, ImpactFindingSummaryDto> summaries = new LinkedHashMap<>();
        accum.forEach((snapId, a) -> summaries.put(snapId, new ImpactFindingSummaryDto(
                a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7]
        )));
        return summaries;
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
        String targetContextKey = nullSafe(comparison.contextId());

        List<ImpactFindingEntity> existingAll = findingRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscContextKeyAscDimensionAscFindingCodeAscSignatureHashAsc(
                        snapshot.getId(),
                        ownerUserId
                );
        Map<FindingIdentity, ImpactFindingEntity> existingByIdentity = new LinkedHashMap<>();
        List<ImpactFindingEntity> existingForContext = new ArrayList<>();
        for (ImpactFindingEntity existing : existingAll) {
            if (Objects.equals(nullSafe(existing.getContextKey()), targetContextKey)) {
                existingForContext.add(existing);
                existingByIdentity.putIfAbsent(identityOf(existing), existing);
            }
        }

        Map<String, ModuleComparisonResponse> moduleCompByKey = new HashMap<>();
        for (ModuleComparisonResponse mod : comparison.moduleComparisons()) {
            moduleCompByKey.put(moduleKey(mod.sourceFile(), mod.module()), mod);
        }

        List<ImpactFindingEntity> toInsert = new ArrayList<>();
        List<ImpactFindingEntity> retainedOrUpdated = new ArrayList<>();
        Set<FindingIdentity> incomingIdentities = new HashSet<>();
        Set<String> modulesWithSufficientEvidence = new HashSet<>();

        for (ModuleImpactSignature modSig : contextSignature.moduleSignatures()) {
            String sourceFile = nullSafe(modSig.sourceFile());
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
            } else {
                modulesWithSufficientEvidence.add(sourceFile);
            }

            String summary = buildSummary(sourceFile, completeness, risk, confidence, modSig.changeCount());
            String diagnosticsJson = toJson(diagnostics);
            String signatureHash = nullSafe(modSig.signatureHash());

            FindingIdentity identity = new FindingIdentity(
                    sourceFile,
                    targetContextKey,
                    DIMENSION_GRAPH_CHANGE,
                    findingCode,
                    signatureHash
            );
            if (!incomingIdentities.add(identity)) {
                continue;
            }

            ImpactFindingEntity existing = existingByIdentity.get(identity);
            if (existing != null) {
                existing.updateDetails(
                        risk.name(),
                        confidence.name(),
                        completeness,
                        modSig.algorithm(),
                        summary,
                        diagnosticsJson
                );
                retainedOrUpdated.add(existing);
            } else {
                toInsert.add(new ImpactFindingEntity(
                        snapshot.getId(),
                        snapshot.getRepositoryId(),
                        ownerUserId,
                        sourceFile,
                        targetContextKey,
                        DIMENSION_GRAPH_CHANGE,
                        findingCode,
                        risk.name(),
                        confidence.name(),
                        completeness,
                        modSig.algorithm(),
                        signatureHash,
                        summary,
                        diagnosticsJson
                ));
            }
        }

        // Preserve existing findings when comparison is empty, UNAVAILABLE, or PARTIAL.
        // Only prune obsolete GRAPH_CHANGE findings for modules where the new comparison has FULL evidence.
        boolean comparisonHasFullEvidence = !contextSignature.moduleSignatures().isEmpty()
                && "FULL".equals(normalizeCompleteness(contextSignature.confidence()));

        List<ImpactFindingEntity> toDelete = new ArrayList<>();
        List<ImpactFindingEntity> preservedExisting = new ArrayList<>();
        for (ImpactFindingEntity existing : existingForContext) {
            FindingIdentity existingIdentity = identityOf(existing);
            if (incomingIdentities.contains(existingIdentity)) {
                continue;
            }
            String modSource = nullSafe(existing.getModuleSourceFile());
            boolean isGraphDimension = DIMENSION_GRAPH_CHANGE.equals(existing.getDimension());
            if (isGraphDimension && comparisonHasFullEvidence && modulesWithSufficientEvidence.contains(modSource)) {
                toDelete.add(existing);
            } else {
                preservedExisting.add(existing);
            }
        }

        if (!toDelete.isEmpty()) {
            findingRepository.deleteAll(toDelete);
            findingRepository.flush();
        }

        List<ImpactFindingEntity> savedNew = toInsert.isEmpty()
                ? List.of()
                : findingRepository.saveAll(toInsert);

        List<ImpactFindingEntity> result = new ArrayList<>(
                retainedOrUpdated.size() + preservedExisting.size() + savedNew.size()
        );
        result.addAll(retainedOrUpdated);
        result.addAll(preservedExisting);
        result.addAll(savedNew);
        result.sort(FINDING_ORDER);

        return result.stream()
                .map(ImpactFindingPersistenceService::toDto)
                .toList();
    }

    /**
     * Persists API compatibility ({@code API_COMPATIBILITY}) and source usage ({@code SOURCE_USAGE})
     * findings into the shared {@code impact_findings} table with deterministic SHA-256 deduplication.
     * Existing rows with the same identity are updated in place to preserve row IDs and avoid duplicates.
     */
    @Transactional
    public List<ImpactFindingDto> persistApiCompatibilityFindings(
            UUID ownerUserId,
            UUID snapshotId,
            String contextKey,
            String defaultModuleSourceFile,
            String graphCompleteness,
            ApiCompatibilityAnalysisResult apiResult
    ) {
        if (apiResult == null) {
            throw new IllegalArgumentException("API compatibility analysis result is required.");
        }
        DependencySnapshotEntity snapshot = requireOwnedSnapshot(ownerUserId, snapshotId);
        String targetContextKey = nullSafe(contextKey);
        String completeness = normalizeCompleteness(graphCompleteness);

        List<ImpactFindingEntity> existingAll = findingRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscContextKeyAscDimensionAscFindingCodeAscSignatureHashAsc(
                        snapshot.getId(),
                        ownerUserId
                );
        Map<FindingIdentity, ImpactFindingEntity> existingByIdentity = new LinkedHashMap<>();
        for (ImpactFindingEntity existing : existingAll) {
            if (Objects.equals(nullSafe(existing.getContextKey()), targetContextKey)) {
                existingByIdentity.putIfAbsent(identityOf(existing), existing);
            }
        }

        List<ImpactFindingEntity> toInsert = new ArrayList<>();
        List<ImpactFindingEntity> retainedOrUpdated = new ArrayList<>();
        Set<FindingIdentity> incomingIdentities = new HashSet<>();

        for (ApiCompatibilityFinding finding : apiResult.findings()) {
            ImpactMapper.MappedImpactFinding mapped = impactMapper.map(finding, defaultModuleSourceFile);
            FindingIdentity identity = new FindingIdentity(
                    nullSafe(mapped.moduleSourceFile()),
                    targetContextKey,
                    mapped.dimension(),
                    mapped.findingCode(),
                    nullSafe(mapped.signatureHash())
            );
            if (!incomingIdentities.add(identity)) {
                continue;
            }
            String diagnosticsJson = toJson(mapped.diagnostics());
            ImpactFindingEntity existing = existingByIdentity.get(identity);
            if (existing != null) {
                existing.updateDetails(
                        mapped.riskCategory().name(),
                        mapped.confidenceLevel().name(),
                        completeness,
                        "SHA-256",
                        mapped.summary(),
                        diagnosticsJson
                );
                retainedOrUpdated.add(existing);
            } else {
                toInsert.add(new ImpactFindingEntity(
                        snapshot.getId(),
                        snapshot.getRepositoryId(),
                        ownerUserId,
                        mapped.moduleSourceFile(),
                        targetContextKey,
                        mapped.dimension(),
                        mapped.findingCode(),
                        mapped.riskCategory().name(),
                        mapped.confidenceLevel().name(),
                        completeness,
                        "SHA-256",
                        mapped.signatureHash(),
                        mapped.summary(),
                        diagnosticsJson
                ));
            }
        }

        List<ImpactFindingEntity> savedNew = toInsert.isEmpty()
                ? List.of()
                : findingRepository.saveAll(toInsert);

        List<ImpactFindingEntity> result = new ArrayList<>(retainedOrUpdated.size() + savedNew.size());
        result.addAll(retainedOrUpdated);
        result.addAll(savedNew);
        result.sort(FINDING_ORDER);

        return result.stream()
                .map(ImpactFindingPersistenceService::toDto)
                .toList();
    }

    private static FindingIdentity identityOf(ImpactFindingEntity entity) {
        return new FindingIdentity(
                nullSafe(entity.getModuleSourceFile()),
                nullSafe(entity.getContextKey()),
                nullSafe(entity.getDimension()),
                nullSafe(entity.getFindingCode()),
                nullSafe(entity.getSignatureHash())
        );
    }

    private record FindingIdentity(
            String moduleSourceFile,
            String contextKey,
            String dimension,
            String findingCode,
            String signatureHash
    ) {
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
