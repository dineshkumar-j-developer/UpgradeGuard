package com.upgradeguard.upgrade.service;

import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.persistence.DependencySnapshotEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotModuleEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotNodeEntity;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.upgrade.persistence.UpgradeCandidateEntity;
import com.upgradeguard.upgrade.persistence.UpgradeCandidateRepository;
import com.upgradeguard.upgrade.service.MavenMetadataVersionSource.MetadataLookupResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class UpgradeCandidateDiscoveryService {

    private static final Comparator<DependencySnapshotModuleEntity> MODULE_ORDER =
            Comparator.comparing(DependencySnapshotModuleEntity::getSourceFile, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(DependencySnapshotModuleEntity::getModuleCoordinates, Comparator.nullsFirst(String::compareTo));

    private static final Comparator<DependencySnapshotNodeEntity> NODE_ORDER =
            Comparator.comparing(DependencySnapshotNodeEntity::getGroupId, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(DependencySnapshotNodeEntity::getArtifactId, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(DependencySnapshotNodeEntity::getClassifier, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(DependencySnapshotNodeEntity::getVersion, Comparator.nullsFirst(String::compareTo));

    private static final Comparator<UpgradeCandidateDto> CANDIDATE_ORDER =
            Comparator.comparing(UpgradeCandidateDto::moduleSourceFile, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(UpgradeCandidateDto::groupId, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(UpgradeCandidateDto::artifactId, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(UpgradeCandidateDto::classifier, Comparator.nullsFirst(String::compareTo))
                    .thenComparing(UpgradeCandidateDto::candidateVersion, Comparator.nullsFirst(String::compareTo));

    private final DependencySnapshotRepository snapshotRepository;
    private final UpgradeCandidateRepository candidateRepository;
    private final MavenMetadataVersionSource metadataVersionSource;

    public UpgradeCandidateDiscoveryService(
            DependencySnapshotRepository snapshotRepository,
            UpgradeCandidateRepository candidateRepository,
            MavenMetadataVersionSource metadataVersionSource
    ) {
        this.snapshotRepository = snapshotRepository;
        this.candidateRepository = candidateRepository;
        this.metadataVersionSource = metadataVersionSource;
    }

    @Transactional(readOnly = true)
    public UpgradeCandidatesResponseDto getCandidates(UUID ownerUserId, UUID snapshotId) {
        DependencySnapshotEntity snapshot = requireOwnedSnapshot(ownerUserId, snapshotId);
        List<UpgradeCandidateEntity> persisted = candidateRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscGroupIdAscArtifactIdAscClassifierAscCandidateVersionAsc(
                        snapshot.getId(),
                        ownerUserId
                );
        List<UpgradeCandidateDto> dtos = persisted.stream()
                .map(UpgradeCandidateDiscoveryService::toDto)
                .sorted(CANDIDATE_ORDER)
                .toList();
        return new UpgradeCandidatesResponseDto(snapshot.getId(), dtos, List.of());
    }

    @Transactional
    public UpgradeCandidatesResponseDto discoverAndPersist(UUID ownerUserId, UUID snapshotId) {
        DependencySnapshotEntity snapshot = requireOwnedSnapshot(ownerUserId, snapshotId);

        List<UpgradeCandidateEntity> existingCandidates = candidateRepository
                .findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscGroupIdAscArtifactIdAscClassifierAscCandidateVersionAsc(
                        snapshot.getId(),
                        ownerUserId
                );
        Map<DependencyIdentity, List<UpgradeCandidateEntity>> existingByDependency = new HashMap<>();
        for (UpgradeCandidateEntity existing : existingCandidates) {
            DependencyIdentity depKey = new DependencyIdentity(
                    existing.getModuleSourceFile(),
                    existing.getGroupId(),
                    existing.getArtifactId(),
                    existing.getClassifier() == null ? "" : existing.getClassifier(),
                    existing.getCurrentVersion()
            );
            existingByDependency.computeIfAbsent(depKey, k -> new ArrayList<>()).add(existing);
        }

        Map<CoordinateKey, MetadataLookupResult> metadataCache = new HashMap<>();
        Set<CandidateIdentity> seenIdentities = new HashSet<>();
        List<UpgradeCandidateEntity> retainedExisting = new ArrayList<>();
        Set<UUID> retainedIds = new HashSet<>();
        List<UpgradeCandidateEntity> entitiesToSave = new ArrayList<>();
        Set<String> diagnostics = new TreeSet<>();

        List<DependencySnapshotModuleEntity> modules = snapshot.getModules().stream()
                .sorted(MODULE_ORDER)
                .toList();

        for (DependencySnapshotModuleEntity module : modules) {
            String moduleSourceFile = module.getSourceFile() == null ? "" : module.getSourceFile();
            List<DependencySnapshotNodeEntity> nodes = module.getNodes().stream()
                    .sorted(NODE_ORDER)
                    .toList();

            for (DependencySnapshotNodeEntity node : nodes) {
                String groupId = node.getGroupId();
                String artifactId = node.getArtifactId();
                String classifier = node.getClassifier() == null ? "" : node.getClassifier();
                String currentVersion = node.getVersion() == null ? "" : node.getVersion().trim();

                if (!node.isResolved()) {
                    diagnostics.add("Skipped unresolved dependency " + groupId + ":" + artifactId + " in " + moduleSourceFile);
                    continue;
                }
                if (groupId == null || groupId.isBlank() || artifactId == null || artifactId.isBlank()) {
                    diagnostics.add("Skipped dependency with missing coordinates in " + moduleSourceFile);
                    continue;
                }
                if (!MavenVersionComparator.isConcreteVersion(currentVersion)) {
                    diagnostics.add("Skipped non-concrete version '" + currentVersion + "' for "
                            + groupId + ":" + artifactId + " in " + moduleSourceFile);
                    continue;
                }

                DependencyIdentity depKey = new DependencyIdentity(
                        moduleSourceFile,
                        groupId,
                        artifactId,
                        classifier,
                        currentVersion
                );

                CoordinateKey coordKey = new CoordinateKey(groupId, artifactId);
                MetadataLookupResult lookup = metadataCache.computeIfAbsent(
                        coordKey,
                        k -> metadataVersionSource.lookupVersions(k.groupId(), k.artifactId())
                );

                if (lookup.hasError()) {
                    diagnostics.add(lookup.diagnostic());
                    List<UpgradeCandidateEntity> previous = existingByDependency.getOrDefault(depKey, List.of());
                    for (UpgradeCandidateEntity prev : previous) {
                        if (prev.getId() != null && retainedIds.add(prev.getId())) {
                            retainedExisting.add(prev);
                        }
                    }
                    continue;
                }

                Optional<String> bestCandidate = MavenVersionComparator.findHighestNewerStableVersion(
                        currentVersion,
                        lookup.versions()
                );
                if (bestCandidate.isEmpty()) {
                    continue;
                }

                String candidateVersion = bestCandidate.get();
                CandidateIdentity identity = new CandidateIdentity(
                        moduleSourceFile,
                        groupId,
                        artifactId,
                        classifier,
                        currentVersion,
                        candidateVersion
                );
                if (!seenIdentities.add(identity)) {
                    continue;
                }

                String updateType = MavenVersionComparator.classifyUpdateType(currentVersion, candidateVersion);
                String metadataSource = (lookup.metadataSource() == null || lookup.metadataSource().isBlank())
                        ? "maven-metadata.xml"
                        : lookup.metadataSource();
                String rationale = "Stable " + updateType + " upgrade from " + currentVersion
                        + " to " + candidateVersion
                        + " available in Maven metadata (" + metadataSource + ").";

                entitiesToSave.add(new UpgradeCandidateEntity(
                        snapshot.getId(),
                        snapshot.getRepositoryId(),
                        ownerUserId,
                        moduleSourceFile,
                        groupId,
                        artifactId,
                        classifier,
                        currentVersion,
                        candidateVersion,
                        updateType,
                        metadataSource,
                        rationale
                ));
            }
        }

        List<UpgradeCandidateEntity> toDelete = existingCandidates.stream()
                .filter(e -> e.getId() == null || !retainedIds.contains(e.getId()))
                .toList();
        if (!toDelete.isEmpty()) {
            candidateRepository.deleteAll(toDelete);
            candidateRepository.flush();
        }

        List<UpgradeCandidateEntity> saved = entitiesToSave.isEmpty()
                ? List.of()
                : candidateRepository.saveAll(entitiesToSave);

        List<UpgradeCandidateDto> dtos = new ArrayList<>(retainedExisting.size() + saved.size());
        for (UpgradeCandidateEntity retained : retainedExisting) {
            dtos.add(toDto(retained));
        }
        for (UpgradeCandidateEntity entity : saved) {
            dtos.add(toDto(entity));
        }
        dtos.sort(CANDIDATE_ORDER);

        return new UpgradeCandidatesResponseDto(snapshot.getId(), dtos, List.copyOf(diagnostics));
    }

    private DependencySnapshotEntity requireOwnedSnapshot(UUID ownerUserId, UUID snapshotId) {
        return snapshotRepository.findByIdAndOwnerUserId(snapshotId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Dependency snapshot not found: " + snapshotId));
    }

    private static UpgradeCandidateDto toDto(UpgradeCandidateEntity entity) {
        return new UpgradeCandidateDto(
                entity.getModuleSourceFile(),
                entity.getGroupId(),
                entity.getArtifactId(),
                entity.getClassifier(),
                entity.getCurrentVersion(),
                entity.getCandidateVersion(),
                entity.getUpdateType(),
                entity.getMetadataSource(),
                entity.getRationale()
        );
    }

    private record CoordinateKey(String groupId, String artifactId) {
    }

    private record DependencyIdentity(
            String moduleSourceFile,
            String groupId,
            String artifactId,
            String classifier,
            String currentVersion
    ) {
    }

    private record CandidateIdentity(
            String moduleSourceFile,
            String groupId,
            String artifactId,
            String classifier,
            String currentVersion,
            String candidateVersion
    ) {
    }

    public record UpgradeCandidateDto(
            String moduleSourceFile,
            String groupId,
            String artifactId,
            String classifier,
            String currentVersion,
            String candidateVersion,
            String updateType,
            String metadataSource,
            String rationale
    ) {
    }

    public record UpgradeCandidatesResponseDto(
            UUID analysisId,
            List<UpgradeCandidateDto> candidates,
            List<String> diagnostics
    ) {
    }
}
