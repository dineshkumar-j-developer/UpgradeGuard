package com.upgradeguard.dependency.persistence;

import com.upgradeguard.common.exception.BadRequestException;
import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.common.response.ApiEnvelope.PaginationMeta;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class DependencyGraphV1Service {

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    private static final Comparator<DependencySnapshotModuleEntity> MODULE_ORDER =
            Comparator.comparing(DependencySnapshotModuleEntity::getSourceFile, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(DependencySnapshotModuleEntity::getModuleCoordinates, Comparator.nullsFirst(String::compareTo));

    private static final Comparator<GraphNodeDto> NODE_ORDER =
            Comparator.comparingInt(GraphNodeDto::depth)
                    .thenComparing(GraphNodeDto::nodeKey, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(GraphNodeDto::scope, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(GraphNodeDto::moduleSourceFile, Comparator.nullsFirst(String::compareTo));

    private static final Comparator<GraphEdgeDto> EDGE_ORDER =
            Comparator.comparing(GraphEdgeDto::fromNodeKey, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(GraphEdgeDto::toNodeKey, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(GraphEdgeDto::scope, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(GraphEdgeDto::moduleSourceFile, Comparator.nullsFirst(String::compareTo));

    private final DependencySnapshotRepository snapshotRepository;

    public DependencyGraphV1Service(DependencySnapshotRepository snapshotRepository) {
        this.snapshotRepository = snapshotRepository;
    }

    @Transactional(readOnly = true)
    public PagedResult<DependencyGraphResponseDto> getDependencies(
            UUID ownerUserId,
            UUID snapshotId,
            String moduleFilter,
            int page,
            int size
    ) {
        validatePagination(page, size);
        DependencySnapshotEntity snapshot = requireOwnedSnapshot(ownerUserId, snapshotId);

        List<DependencySnapshotModuleEntity> modules = snapshot.getModules().stream()
                .filter(m -> moduleFilter == null || moduleFilter.isBlank() || moduleFilter.equals(m.getSourceFile()))
                .sorted(MODULE_ORDER)
                .toList();

        List<GraphNodeDto> allNodes = new ArrayList<>();
        List<GraphEdgeDto> allEdges = new ArrayList<>();
        List<ModuleSummaryDto> moduleSummaries = new ArrayList<>();

        for (DependencySnapshotModuleEntity module : modules) {
            List<GraphNodeDto> moduleNodes = module.getNodes().stream()
                    .map(n -> new GraphNodeDto(
                            n.getId(),
                            module.getSourceFile(),
                            n.getNodeKey(),
                            n.getGroupId(),
                            n.getArtifactId(),
                            n.getVersion(),
                            n.getPackaging(),
                            n.getClassifier(),
                            n.getScope(),
                            n.isOptional(),
                            n.isDirect(),
                            n.getDepth(),
                            n.isResolved() ? "RESOLVED" : "UNRESOLVED"
                    ))
                    .sorted(NODE_ORDER)
                    .toList();

            List<GraphEdgeDto> moduleEdges = module.getNodes().stream()
                    .filter(n -> n.getParentNodeKey() != null && !n.getParentNodeKey().isBlank())
                    .map(n -> new GraphEdgeDto(
                            module.getSourceFile(),
                            n.getParentNodeKey(),
                            n.getNodeKey(),
                            n.getScope(),
                            n.isOptional()
                    ))
                    .sorted(EDGE_ORDER)
                    .toList();

            allNodes.addAll(moduleNodes);
            allEdges.addAll(moduleEdges);
            moduleSummaries.add(new ModuleSummaryDto(
                    module.getSourceFile(),
                    module.getModuleCoordinates(),
                    module.isComplete(),
                    moduleNodes.size(),
                    moduleEdges.size()
            ));
        }

        allNodes.sort(NODE_ORDER);
        allEdges.sort(EDGE_ORDER);

        PaginationMeta pagination = buildPagination(page, size, allNodes.size());
        List<GraphNodeDto> pagedNodes = slice(allNodes, page, size);
        Set<ModuleNodeKey> pagedKeys = new HashSet<>();
        for (GraphNodeDto node : pagedNodes) {
            pagedKeys.add(new ModuleNodeKey(node.moduleSourceFile(), node.nodeKey()));
        }
        List<GraphEdgeDto> pagedEdges = allEdges.stream()
                .filter(e -> pagedKeys.contains(new ModuleNodeKey(e.moduleSourceFile(), e.toNodeKey())))
                .toList();

        return new PagedResult<>(
                new DependencyGraphResponseDto(
                        snapshot.getId(),
                        snapshot.getContextKey(),
                        snapshot.getStatus(),
                        snapshot.isComplete(),
                        moduleSummaries,
                        pagedNodes,
                        pagedEdges
                ),
                pagination
        );
    }

    @Transactional(readOnly = true)
    public PagedResult<DependencyDiffResponseDto> compareSnapshots(
            UUID ownerUserId,
            UUID baselineSnapshotId,
            UUID candidateSnapshotId,
            int page,
            int size
    ) {
        validatePagination(page, size);
        DependencySnapshotEntity baseline = requireOwnedSnapshot(ownerUserId, baselineSnapshotId);
        DependencySnapshotEntity candidate = requireOwnedSnapshot(ownerUserId, candidateSnapshotId);

        Map<ModuleCoordinateKey, String> baselineVersions = indexCoordinateVersions(baseline);
        Map<ModuleCoordinateKey, String> candidateVersions = indexCoordinateVersions(candidate);

        Set<ModuleCoordinateKey> allKeys = new TreeSet<>();
        allKeys.addAll(baselineVersions.keySet());
        allKeys.addAll(candidateVersions.keySet());

        int upgradedCount = 0;
        int addedCount = 0;
        int removedCount = 0;
        int unchangedCount = 0;
        List<DependencyChangeDto> changes = new ArrayList<>();

        for (ModuleCoordinateKey key : allKeys) {
            String groupId = key.groupId();
            String artifactId = key.artifactId();
            String fromVersion = baselineVersions.get(key);
            String toVersion = candidateVersions.get(key);

            if (fromVersion == null) {
                addedCount++;
                changes.add(new DependencyChangeDto(groupId, artifactId, "ADDED", null, toVersion));
            } else if (toVersion == null) {
                removedCount++;
                changes.add(new DependencyChangeDto(groupId, artifactId, "REMOVED", fromVersion, null));
            } else if (!fromVersion.equals(toVersion)) {
                upgradedCount++;
                changes.add(new DependencyChangeDto(groupId, artifactId, "UPGRADED", fromVersion, toVersion));
            } else {
                unchangedCount++;
            }
        }

        PaginationMeta pagination = buildPagination(page, size, changes.size());
        return new PagedResult<>(
                new DependencyDiffResponseDto(
                        baseline.getId(),
                        candidate.getId(),
                        baseline.getStatus(),
                        candidate.getStatus(),
                        new DiffSummaryDto(upgradedCount, addedCount, removedCount, unchangedCount),
                        slice(changes, page, size)
                ),
                pagination
        );
    }

    private DependencySnapshotEntity requireOwnedSnapshot(UUID ownerUserId, UUID snapshotId) {
        return snapshotRepository.findByIdAndOwnerUserId(snapshotId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Dependency snapshot not found: " + snapshotId));
    }

    private Map<ModuleCoordinateKey, String> indexCoordinateVersions(DependencySnapshotEntity snapshot) {
        Map<ModuleCoordinateKey, String> versions = new TreeMap<>();
        List<DependencySnapshotModuleEntity> modules = snapshot.getModules().stream()
                .sorted(MODULE_ORDER)
                .toList();
        for (DependencySnapshotModuleEntity module : modules) {
            String moduleSourceFile = module.getSourceFile() == null ? "" : module.getSourceFile();
            for (DependencySnapshotNodeEntity node : module.getNodes()) {
                String classifier = node.getClassifier() == null ? "" : node.getClassifier();
                ModuleCoordinateKey key = new ModuleCoordinateKey(
                        moduleSourceFile,
                        node.getGroupId(),
                        node.getArtifactId(),
                        classifier
                );
                versions.putIfAbsent(key, node.getVersion() == null ? "" : node.getVersion());
            }
        }
        return versions;
    }

    private record ModuleNodeKey(String moduleSourceFile, String nodeKey) {
    }

    private record ModuleCoordinateKey(
            String moduleSourceFile,
            String groupId,
            String artifactId,
            String classifier
    ) implements Comparable<ModuleCoordinateKey> {
        private static final Comparator<ModuleCoordinateKey> ORDER =
                Comparator.comparing(ModuleCoordinateKey::moduleSourceFile, Comparator.nullsFirst(String::compareTo))
                        .thenComparing(ModuleCoordinateKey::groupId, Comparator.nullsFirst(String::compareTo))
                        .thenComparing(ModuleCoordinateKey::artifactId, Comparator.nullsFirst(String::compareTo))
                        .thenComparing(ModuleCoordinateKey::classifier, Comparator.nullsFirst(String::compareTo));

        @Override
        public int compareTo(ModuleCoordinateKey other) {
            return ORDER.compare(this, other);
        }
    }

    private void validatePagination(int page, int size) {
        if (page < 0) {
            throw new BadRequestException("page must be greater than or equal to 0.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
    }

    private PaginationMeta buildPagination(int page, int size, long totalElements) {
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / size);
        return new PaginationMeta(page, size, totalElements, totalPages);
    }

    private <T> List<T> slice(List<T> items, int page, int size) {
        int fromIndex = page * size;
        if (fromIndex >= items.size()) {
            return List.of();
        }
        int toIndex = Math.min(fromIndex + size, items.size());
        return items.subList(fromIndex, toIndex);
    }

    public record PagedResult<T>(T data, PaginationMeta pagination) {
    }

    public record ModuleSummaryDto(
            String sourceFile,
            String moduleCoordinates,
            boolean complete,
            int nodeCount,
            int edgeCount
    ) {
    }

    public record GraphNodeDto(
            UUID id,
            String moduleSourceFile,
            String nodeKey,
            String groupId,
            String artifactId,
            String version,
            String packaging,
            String classifier,
            String scope,
            boolean optional,
            boolean direct,
            int depth,
            String resolutionStatus
    ) {
    }

    public record GraphEdgeDto(
            String moduleSourceFile,
            String fromNodeKey,
            String toNodeKey,
            String scope,
            boolean optional
    ) {
    }

    public record DependencyGraphResponseDto(
            UUID analysisId,
            String contextKey,
            String status,
            boolean complete,
            List<ModuleSummaryDto> modules,
            List<GraphNodeDto> nodes,
            List<GraphEdgeDto> edges
    ) {
    }

    public record DiffSummaryDto(
            int upgradedCount,
            int addedCount,
            int removedCount,
            int unchangedCount
    ) {
    }

    public record DependencyChangeDto(
            String groupId,
            String artifactId,
            String changeType,
            String fromVersion,
            String toVersion
    ) {
    }

    public record DependencyDiffResponseDto(
            UUID baselineAnalysisId,
            UUID candidateAnalysisId,
            String baselineStatus,
            String candidateStatus,
            DiffSummaryDto summary,
            List<DependencyChangeDto> changes
    ) {
    }
}
