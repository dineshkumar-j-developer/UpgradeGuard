package com.upgradeguard.dependency.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.discovery.*;
import com.upgradeguard.dependency.graph.*;
import com.upgradeguard.repository.entity.RepositoryConnection;
import com.upgradeguard.repository.service.RepositoryOwnershipService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

@Service
public class MavenSnapshotService {

    private final RepositoryOwnershipService repositoryOwnershipService;
    private final DependencyDiscoveryService dependencyDiscoveryService;
    private final ContextDependencyGraphService contextDependencyGraphService;
    private final DependencySnapshotRepository snapshotRepository;
    private final ObjectMapper objectMapper;

    public MavenSnapshotService(
            RepositoryOwnershipService repositoryOwnershipService,
            DependencyDiscoveryService dependencyDiscoveryService,
            ContextDependencyGraphService contextDependencyGraphService,
            DependencySnapshotRepository snapshotRepository,
            ObjectMapper objectMapper
    ) {
        this.repositoryOwnershipService = repositoryOwnershipService;
        this.dependencyDiscoveryService = dependencyDiscoveryService;
        this.contextDependencyGraphService = contextDependencyGraphService;
        this.snapshotRepository = snapshotRepository;
        this.objectMapper = objectMapper;
    }

    public RepositoryDiscoveryV1Dto discoverRepository(UUID ownerUserId, UUID repositoryId)
            throws IOException, InterruptedException {
        RepositoryConnection connection = repositoryOwnershipService.requireOwnedRepository(ownerUserId, repositoryId);
        List<BuildFileContent> buildFiles = dependencyDiscoveryService.discoverBuildFiles(connection.getRepositoryUrl());

        List<PomMetadataDto> pomFiles = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        String detectedTool = "UNKNOWN";

        for (BuildFileContent bf : buildFiles) {
            if (bf.buildTool() == BuildTool.MAVEN) {
                detectedTool = BuildTool.MAVEN.name();
                pomFiles.add(new PomMetadataDto(bf.filePath(), bf.role().name(), "pom"));
            } else if ("UNKNOWN".equals(detectedTool)) {
                detectedTool = bf.buildTool().name();
                diagnostics.add("Unsupported build tool detected at " + bf.filePath() + ": " + bf.buildTool());
            }
        }

        List<ProfileSummaryDto> profiles = List.of();
        if (BuildTool.MAVEN.name().equals(detectedTool)) {
            try {
                profiles = new MavenProfileDiscovery().discover(buildFiles).stream()
                        .map(p -> new ProfileSummaryDto(p.profileId(), p.activeByDefault()))
                        .toList();
            } catch (Exception ex) {
                diagnostics.add("Profile discovery diagnostic: " + ex.getMessage());
            }
        }

        return new RepositoryDiscoveryV1Dto(
                repositoryId,
                null,
                detectedTool,
                pomFiles,
                profiles,
                diagnostics
        );
    }

    public SnapshotDetailDto analyzeAndPersist(
            UUID ownerUserId,
            UUID repositoryId,
            String commitSha,
            MavenResolverConfiguration resolverConfiguration
    ) throws IOException, InterruptedException {
        RepositoryConnection connection = repositoryOwnershipService.requireOwnedRepository(ownerUserId, repositoryId);
        List<BuildFileContent> buildFiles = dependencyDiscoveryService.discoverBuildFiles(connection.getRepositoryUrl());
        return analyzeBuildFilesAndPersist(
                ownerUserId,
                repositoryId,
                commitSha,
                buildFiles,
                resolverConfiguration != null ? resolverConfiguration : MavenResolverConfiguration.offline(Path.of(System.getProperty("java.io.tmpdir"), "ug-m2-offline"))
        );
    }

    @Transactional
    public SnapshotDetailDto analyzeBuildFilesAndPersist(
            UUID ownerUserId,
            UUID repositoryId,
            String commitSha,
            List<BuildFileContent> buildFiles,
            MavenResolverConfiguration resolverConfiguration
    ) throws IOException {
        repositoryOwnershipService.requireOwnedRepository(ownerUserId, repositoryId);

        List<BuildFileContent> mavenFiles = buildFiles.stream()
                .filter(bf -> bf.buildTool() == BuildTool.MAVEN)
                .toList();

        if (mavenFiles.isEmpty()) {
            DependencySnapshotEntity empty = new DependencySnapshotEntity(
                    repositoryId,
                    ownerUserId,
                    null,
                    commitSha,
                    "baseline-default",
                    "FAILED",
                    false,
                    toJson(List.of("No Maven pom.xml files discovered in repository."))
            );
            return toDetailDto(snapshotRepository.save(empty));
        }

        MavenBuildContext baselineContext = new MavenBuildContext(
                "21",
                "Linux",
                "unix",
                "amd64",
                null,
                Map.of(),
                Map.of(),
                null,
                Set.of(),
                Set.of()
        );
        GeneratedBuildContext generated = new GeneratedBuildContext(
                "baseline-jdk21",
                baselineContext,
                Set.of(),
                Set.of(),
                "BASELINE"
        );

        ContextDependencyGraph graph = contextDependencyGraphService.resolveGraphForContext(
                mavenFiles,
                generated,
                resolverConfiguration
        );

        String status = graph.complete() ? "COMPLETED" : "PARTIAL";
        List<String> diagMessages = graph.diagnostics().stream()
                .map(d -> d.severity() + ": " + d.message())
                .toList();

        DependencySnapshotEntity snapshot = new DependencySnapshotEntity(
                repositoryId,
                ownerUserId,
                null,
                commitSha,
                generated.contextId(),
                status,
                graph.complete(),
                toJson(diagMessages)
        );

        for (ModuleDependencyGraph moduleGraph : graph.moduleGraphs()) {
            DependencySnapshotModuleEntity moduleEntity = new DependencySnapshotModuleEntity(
                    moduleGraph.sourceFile(),
                    moduleGraph.moduleCoordinates(),
                    moduleGraph.complete(),
                    toJson(moduleGraph.unresolvedArtifacts()),
                    toJson(moduleGraph.versionConflicts())
            );

            Map<String, String> parentByTarget = new HashMap<>();
            for (DependencyGraphEdge edge : moduleGraph.edges()) {
                parentByTarget.putIfAbsent(edge.to(), edge.from());
            }

            Set<String> seenNodeKeys = new HashSet<>();
            for (DependencyGraphNode node : moduleGraph.nodes()) {
                if (!seenNodeKeys.add(node.id())) {
                    continue;
                }
                ArtifactCoordinate coord = node.coordinate();
                moduleEntity.addNode(new DependencySnapshotNodeEntity(
                        node.id(),
                        coord.groupId(),
                        coord.artifactId(),
                        coord.version(),
                        coord.extension(),
                        coord.classifier(),
                        node.scope(),
                        node.optional(),
                        node.depth() == 1,
                        node.depth(),
                        node.resolved(),
                        parentByTarget.get(node.id())
                ));
            }
            snapshot.addModule(moduleEntity);
        }

        return toDetailDto(snapshotRepository.save(snapshot));
    }

    @Transactional(readOnly = true)
    public List<SnapshotSummaryDto> listSnapshots(UUID ownerUserId, UUID repositoryId) {
        repositoryOwnershipService.requireOwnedRepository(ownerUserId, repositoryId);
        return snapshotRepository.findByRepositoryIdAndOwnerUserIdOrderByCreatedAtDesc(repositoryId, ownerUserId).stream()
                .map(this::toSummaryDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public SnapshotDetailDto getSnapshot(UUID ownerUserId, UUID repositoryId, UUID snapshotId) {
        repositoryOwnershipService.requireOwnedRepository(ownerUserId, repositoryId);
        DependencySnapshotEntity entity = snapshotRepository
                .findByIdAndRepositoryIdAndOwnerUserId(snapshotId, repositoryId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Dependency snapshot not found: " + snapshotId));
        return toDetailDto(entity);
    }

    private SnapshotSummaryDto toSummaryDto(DependencySnapshotEntity e) {
        int moduleCount = e.getModules().size();
        int nodeCount = e.getModules().stream().mapToInt(m -> m.getNodes().size()).sum();
        return new SnapshotSummaryDto(
                e.getId(),
                e.getRepositoryId(),
                e.getCommitSha(),
                e.getContextKey(),
                e.getStatus(),
                e.isComplete(),
                moduleCount,
                nodeCount,
                e.getCreatedAt()
        );
    }

    private SnapshotDetailDto toDetailDto(DependencySnapshotEntity e) {
        List<ModuleSnapshotDto> modules = e.getModules().stream()
                .map(m -> new ModuleSnapshotDto(
                        m.getId(),
                        m.getSourceFile(),
                        m.getModuleCoordinates(),
                        m.isComplete(),
                        m.getNodes().stream()
                                .map(n -> new NodeSnapshotDto(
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
                                        n.isResolved(),
                                        n.getParentNodeKey()
                                ))
                                .toList(),
                        m.getUnresolvedJson(),
                        m.getConflictsJson()
                ))
                .toList();
        return new SnapshotDetailDto(
                e.getId(),
                e.getRepositoryId(),
                e.getCommitSha(),
                e.getContextKey(),
                e.getStatus(),
                e.isComplete(),
                e.getDiagnosticsJson(),
                e.getCreatedAt(),
                modules
        );
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return "[]";
        }
    }

    public record RepositoryDiscoveryV1Dto(
            UUID repositoryId,
            String commitSha,
            String buildTool,
            List<PomMetadataDto> pomFiles,
            List<ProfileSummaryDto> profiles,
            List<String> diagnostics
    ) {
    }

    public record PomMetadataDto(String path, String role, String packaging) {
    }

    public record ProfileSummaryDto(String id, boolean activeByDefault) {
    }

    public record SnapshotSummaryDto(
            UUID id,
            UUID repositoryId,
            String commitSha,
            String contextKey,
            String status,
            boolean complete,
            int moduleCount,
            int nodeCount,
            Instant createdAt
    ) {
    }

    public record SnapshotDetailDto(
            UUID id,
            UUID repositoryId,
            String commitSha,
            String contextKey,
            String status,
            boolean complete,
            String diagnosticsJson,
            Instant createdAt,
            List<ModuleSnapshotDto> modules
    ) {
    }

    public record ModuleSnapshotDto(
            UUID id,
            String sourceFile,
            String moduleCoordinates,
            boolean complete,
            List<NodeSnapshotDto> nodes,
            String unresolvedJson,
            String conflictsJson
    ) {
    }

    public record NodeSnapshotDto(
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
            boolean resolved,
            String parentNodeKey
    ) {
    }
}
