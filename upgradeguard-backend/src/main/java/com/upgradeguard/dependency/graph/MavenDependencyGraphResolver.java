package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;
import com.upgradeguard.dependency.discovery.EffectiveModelBundle;
import com.upgradeguard.dependency.discovery.MavenBuildContext;
import org.apache.maven.model.Model;
import org.apache.maven.repository.internal.MavenRepositorySystemUtils;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.collection.CollectRequest;
import org.eclipse.aether.collection.CollectResult;
import org.eclipse.aether.collection.DependencyCollectionException;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.graph.DependencyNode;
import org.eclipse.aether.graph.Exclusion;
import org.eclipse.aether.repository.LocalRepository;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactDescriptorException;
import org.eclipse.aether.resolution.ArtifactDescriptorRequest;
import org.eclipse.aether.resolution.ArtifactDescriptorResult;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.supplier.RepositorySystemSupplier;
import org.eclipse.aether.util.graph.manager.DependencyManagerUtils;
import org.eclipse.aether.util.graph.transformer.ChainedDependencyGraphTransformer;
import org.eclipse.aether.util.graph.transformer.ConflictResolver;
import org.eclipse.aether.util.graph.transformer.JavaDependencyContextRefiner;
import org.eclipse.aether.util.graph.transformer.JavaScopeDeriver;
import org.eclipse.aether.util.graph.transformer.JavaScopeSelector;
import org.eclipse.aether.util.graph.transformer.NearestVersionSelector;
import org.eclipse.aether.util.graph.transformer.SimpleOptionalitySelector;
import org.eclipse.aether.util.repository.SimpleArtifactDescriptorPolicy;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class MavenDependencyGraphResolver {

    private static final Pattern CREDENTIAL_URL_PATTERN =
            Pattern.compile("(https?://)[^/@\\s]+:[^/@\\s]+@");

    private final RepositorySystem repositorySystem;

    public MavenDependencyGraphResolver() {
        this.repositorySystem = new RepositorySystemSupplier().get();
    }

    public ModuleDependencyGraph resolveModule(
            EffectiveModelBundle bundle,
            MavenBuildContext context,
            MavenResolverConfiguration config
    ) {
        List<DiscoveryDiagnostic> diagnostics = new ArrayList<>(bundle.diagnostics());
        List<UnresolvedArtifact> unresolvedArtifacts = new ArrayList<>();

        Model model = bundle.effectiveModel();
        if (model == null) {
            return new ModuleDependencyGraph(
                    bundle.sourceFile(),
                    "unknown:unknown:unknown",
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.copyOf(diagnostics),
                    false
            );
        }

        String groupId = nonNullOr(model.getGroupId(), "unknown");
        String artifactId = nonNullOr(model.getArtifactId(), "unknown");
        String version = nonNullOr(model.getVersion(), "unknown");
        String moduleCoords = groupId + ":" + artifactId + ":" + version;

        DefaultRepositorySystemSession session = createSession(context, config);
        List<RemoteRepository> remoteRepositories = buildRemoteRepositories(config);

        CollectRequest collectRequest = new CollectRequest();
        collectRequest.setRepositories(remoteRepositories);

        for (org.apache.maven.model.Dependency dep : model.getDependencies()) {
            if (dep.getVersion() == null || dep.getVersion().isBlank()) {
                unresolvedArtifacts.add(new UnresolvedArtifact(
                        dep.getGroupId() + ":" + dep.getArtifactId() + ":?",
                        moduleCoords,
                        "Missing version after effective model resolution"
                ));
                diagnostics.add(new DiscoveryDiagnostic(
                        bundle.sourceFile(),
                        "WARNING",
                        "Unresolved dependency version for "
                                + dep.getGroupId() + ":" + dep.getArtifactId()
                ));
                continue;
            }
            collectRequest.addDependency(toAetherDependency(dep));
        }

        if (model.getDependencyManagement() != null) {
            for (org.apache.maven.model.Dependency managed :
                    model.getDependencyManagement().getDependencies()) {
                if ("import".equals(managed.getScope())
                        && "pom".equals(managed.getType())) {
                    continue;
                }
                if (managed.getVersion() != null && !managed.getVersion().isBlank()) {
                    collectRequest.addManagedDependency(toAetherDependency(managed));
                }
            }
        }

        CollectResult collectResult;
        try {
            collectResult = repositorySystem.collectDependencies(session, collectRequest);
        } catch (DependencyCollectionException e) {
            collectResult = e.getResult();
            if (collectResult == null || collectResult.getRoot() == null) {
                diagnostics.add(new DiscoveryDiagnostic(
                        bundle.sourceFile(),
                        "ERROR",
                        "Dependency graph collection failed: " + sanitizeMessage(e.getMessage())
                ));
                return new ModuleDependencyGraph(
                        bundle.sourceFile(),
                        moduleCoords,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.copyOf(unresolvedArtifacts),
                        List.copyOf(diagnostics),
                        false
                );
            }
        }

        recordCollectionExceptions(
                bundle.sourceFile(),
                moduleCoords,
                collectResult.getExceptions(),
                unresolvedArtifacts,
                diagnostics
        );

        DependencyNode root = collectResult.getRoot();
        Map<String, MutableNode> nodesById = new LinkedHashMap<>();
        List<DependencyGraphEdge> edges = new ArrayList<>();
        List<VersionConflict> conflicts = new ArrayList<>();
        Map<String, List<String>> winnerPathsById = new HashMap<>();

        if (root != null) {
            // First pass: capture winning node paths for conflict reporting.
            indexWinningPaths(root, List.of(moduleCoords), winnerPathsById);
            // Second pass: traverse all nodes including verbose conflict losers.
            traverseGraph(
                    bundle.sourceFile(),
                    moduleCoords,
                    root,
                    List.of(moduleCoords),
                    0,
                    session,
                    remoteRepositories,
                    nodesById,
                    edges,
                    conflicts,
                    winnerPathsById,
                    unresolvedArtifacts,
                    diagnostics
            );
        }

        List<DependencyGraphNode> nodes = nodesById.values().stream()
                .map(MutableNode::toImmutable)
                .toList();

        boolean complete = unresolvedArtifacts.isEmpty()
                && diagnostics.stream().noneMatch(d -> "ERROR".equals(d.severity()));

        return new ModuleDependencyGraph(
                bundle.sourceFile(),
                moduleCoords,
                nodes,
                List.copyOf(edges),
                List.copyOf(conflicts),
                List.copyOf(unresolvedArtifacts),
                List.copyOf(diagnostics),
                complete
        );
    }

    private DefaultRepositorySystemSession createSession(
            MavenBuildContext context,
            MavenResolverConfiguration config
    ) {
        DefaultRepositorySystemSession session =
                MavenRepositorySystemUtils.newSession();

        session.setLocalRepositoryManager(
                repositorySystem.newLocalRepositoryManager(
                        session,
                        new LocalRepository(config.localRepositoryPath().toFile())
                )
        );
        session.setOffline(config.offline());
        session.setConfigProperty(ConflictResolver.CONFIG_PROP_VERBOSE, Boolean.TRUE);
        session.setConfigProperty(DependencyManagerUtils.CONFIG_PROP_VERBOSE, Boolean.TRUE);
        session.setDependencyGraphTransformer(
                new ChainedDependencyGraphTransformer(
                        new ConflictResolver(
                                new NearestVersionSelector(),
                                new JavaScopeSelector(),
                                new SimpleOptionalitySelector(),
                                new JavaScopeDeriver()
                        ),
                        new JavaDependencyContextRefiner()
                )
        );
        // Keep descriptor collection moving so missing transitive POMs are
        // reported as unresolved rather than aborting the whole graph.
        session.setArtifactDescriptorPolicy(
                new SimpleArtifactDescriptorPolicy(true, false)
        );

        // Explicitly isolate session properties from host JVM.
        Map<String, String> systemProps = context == null
                ? Map.of()
                : context.systemProperties();
        Map<String, String> userProps = context == null
                ? Map.of()
                : context.userProperties();
        session.setSystemProperties(systemProps);
        session.setUserProperties(userProps);

        return session;
    }

    private List<RemoteRepository> buildRemoteRepositories(
            MavenResolverConfiguration config
    ) {
        List<RemoteRepository> repos = new ArrayList<>();
        for (MavenResolverConfiguration.RemoteRepositoryConfig repo :
                config.remoteRepositories()) {
            repos.add(new RemoteRepository.Builder(
                    repo.id(),
                    repo.type(),
                    repo.url()
            ).build());
        }
        return repos;
    }

    private Dependency toAetherDependency(org.apache.maven.model.Dependency dep) {
        Artifact artifact = new DefaultArtifact(
                dep.getGroupId(),
                dep.getArtifactId(),
                dep.getClassifier() == null ? "" : dep.getClassifier(),
                dep.getType() == null || dep.getType().isBlank() ? "jar" : dep.getType(),
                dep.getVersion()
        );
        Collection<Exclusion> exclusions = new ArrayList<>();
        if (dep.getExclusions() != null) {
            for (org.apache.maven.model.Exclusion ex : dep.getExclusions()) {
                exclusions.add(new Exclusion(
                        ex.getGroupId(),
                        ex.getArtifactId(),
                        "*",
                        "*"
                ));
            }
        }
        String scope = (dep.getScope() == null || dep.getScope().isBlank())
                ? "compile"
                : dep.getScope();
        return new Dependency(artifact, scope, dep.isOptional(), exclusions);
    }

    private void indexWinningPaths(
            DependencyNode node,
            List<String> currentPath,
            Map<String, List<String>> winnerPathsById
    ) {
        for (DependencyNode child : node.getChildren()) {
            DependencyNode winner =
                    (DependencyNode) child.getData().get(ConflictResolver.NODE_DATA_WINNER);
            if (winner != null) {
                continue;
            }
            String childId = toCoordinate(child.getArtifact()).coordinates();
            List<String> nextPath = append(currentPath, childId);
            winnerPathsById.putIfAbsent(childId, nextPath);
            indexWinningPaths(child, nextPath, winnerPathsById);
        }
    }

    private void traverseGraph(
            String sourceFile,
            String moduleCoords,
            DependencyNode parentNode,
            List<String> currentPath,
            int parentDepth,
            DefaultRepositorySystemSession session,
            List<RemoteRepository> remoteRepositories,
            Map<String, MutableNode> nodesById,
            List<DependencyGraphEdge> edges,
            List<VersionConflict> conflicts,
            Map<String, List<String>> winnerPathsById,
            List<UnresolvedArtifact> unresolvedArtifacts,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        String fromId = parentDepth == 0
                ? moduleCoords
                : toCoordinate(parentNode.getArtifact()).coordinates();

        for (DependencyNode child : parentNode.getChildren()) {
            Dependency dep = child.getDependency();
            ArtifactCoordinate coord = toCoordinate(child.getArtifact());
            String childId = coord.coordinates();
            List<String> childPath = append(currentPath, childId);
            int childDepth = parentDepth + 1;

            String premanagedVersion = (String) child.getData()
                    .get(DependencyManagerUtils.NODE_DATA_PREMANAGED_VERSION);
            String declaredVersion = premanagedVersion != null
                    ? premanagedVersion
                    : coord.version();

            DependencyNode winner =
                    (DependencyNode) child.getData().get(ConflictResolver.NODE_DATA_WINNER);

            boolean mediated = premanagedVersion != null
                    && !premanagedVersion.equals(coord.version());

            if (winner != null) {
                ArtifactCoordinate winnerCoord = toCoordinate(winner.getArtifact());
                String winnerId = winnerCoord.coordinates();
                boolean versionDiffers = !winnerCoord.version().equals(coord.version());
                if (versionDiffers) {
                    mediated = true;
                    List<String> winningPath = winnerPathsById.getOrDefault(winnerId, List.of(winnerId));
                    String reason = determineMediationReason(
                            premanagedVersion,
                            winner,
                            winningPath.size(),
                            childPath.size()
                    );
                    conflicts.add(new VersionConflict(
                            coord.versionlessKey(),
                            winnerCoord.version(),
                            coord.version(),
                            reason,
                            winningPath,
                            childPath
                    ));
                }

                edges.add(new DependencyGraphEdge(
                        fromId,
                        winnerId,
                        dep == null ? "compile" : dep.getScope(),
                        dep != null && dep.isOptional(),
                        extractExclusions(dep),
                        declaredVersion,
                        mediated
                ));
                continue;
            }

            boolean descriptorResolved = verifyDescriptorReadable(
                    sourceFile,
                    fromId,
                    child.getArtifact(),
                    session,
                    remoteRepositories,
                    unresolvedArtifacts,
                    diagnostics
            );

            MutableNode mutable = nodesById.computeIfAbsent(
                    childId,
                    ignored -> new MutableNode(
                            childId,
                            coord,
                            dep == null ? "compile" : dep.getScope(),
                            dep != null && dep.isOptional(),
                            childDepth,
                            descriptorResolved,
                            premanagedVersion != null ? coord.version() : null
                    )
            );
            mutable.depth = Math.min(mutable.depth, childDepth);
            mutable.resolved = mutable.resolved && descriptorResolved;
            mutable.paths.add(childPath);

            edges.add(new DependencyGraphEdge(
                    fromId,
                    childId,
                    dep == null ? "compile" : dep.getScope(),
                    dep != null && dep.isOptional(),
                    extractExclusions(dep),
                    declaredVersion,
                    mediated
            ));

            traverseGraph(
                    sourceFile,
                    moduleCoords,
                    child,
                    childPath,
                    childDepth,
                    session,
                    remoteRepositories,
                    nodesById,
                    edges,
                    conflicts,
                    winnerPathsById,
                    unresolvedArtifacts,
                    diagnostics
            );
        }
    }

    private boolean verifyDescriptorReadable(
            String sourceFile,
            String requestedBy,
            Artifact artifact,
            DefaultRepositorySystemSession session,
            List<RemoteRepository> remoteRepositories,
            List<UnresolvedArtifact> unresolvedArtifacts,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        DefaultRepositorySystemSession strictSession =
                new DefaultRepositorySystemSession(session);
        strictSession.setArtifactDescriptorPolicy(
                new SimpleArtifactDescriptorPolicy(false, false)
        );
        ArtifactDescriptorRequest request = new ArtifactDescriptorRequest(
                artifact,
                remoteRepositories,
                null
        );
        try {
            ArtifactDescriptorResult result =
                    repositorySystem.readArtifactDescriptor(strictSession, request);
            return result != null;
        } catch (ArtifactDescriptorException e) {
            String coords = toCoordinate(artifact).coordinates();
            if (unresolvedArtifacts.stream().noneMatch(u ->
                    coords.equals(u.coordinates()) && requestedBy.equals(u.requestedBy()))) {
                String safeMessage = sanitizeMessage(e.getMessage());
                unresolvedArtifacts.add(new UnresolvedArtifact(
                        coords,
                        requestedBy,
                        safeMessage
                ));
                diagnostics.add(new DiscoveryDiagnostic(
                        sourceFile,
                        "WARNING",
                        "Unresolved artifact descriptor for " + coords + ": " + safeMessage
                ));
            }
            return false;
        }
    }

    private String determineMediationReason(
            String premanagedVersion,
            DependencyNode winner,
            int winningDepth,
            int overriddenDepth
    ) {
        if (winner.getData().get(DependencyManagerUtils.NODE_DATA_PREMANAGED_VERSION) != null
                || premanagedVersion != null) {
            return "DEPENDENCY_MANAGEMENT";
        }
        if (winningDepth < overriddenDepth) {
            return "NEAREST_DEFINITION";
        }
        return "FIRST_DECLARATION";
    }

    private void recordCollectionExceptions(
            String sourceFile,
            String moduleCoords,
            List<Exception> exceptions,
            List<UnresolvedArtifact> unresolvedArtifacts,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        if (exceptions == null) {
            return;
        }
        for (Exception ex : exceptions) {
            String coords = moduleCoords;
            if (ex instanceof ArtifactDescriptorException ade
                    && ade.getResult() != null
                    && ade.getResult().getRequest() != null
                    && ade.getResult().getRequest().getArtifact() != null) {
                coords = toCoordinate(ade.getResult().getRequest().getArtifact()).coordinates();
            } else if (ex instanceof ArtifactResolutionException are
                    && are.getResult() != null
                    && are.getResult().getRequest() != null
                    && are.getResult().getRequest().getArtifact() != null) {
                coords = toCoordinate(are.getResult().getRequest().getArtifact()).coordinates();
            }
            String safeMessage = sanitizeMessage(ex.getMessage());
            unresolvedArtifacts.add(new UnresolvedArtifact(
                    coords,
                    moduleCoords,
                    safeMessage
            ));
            diagnostics.add(new DiscoveryDiagnostic(
                    sourceFile,
                    "WARNING",
                    "Dependency collection issue for " + coords + ": " + safeMessage
            ));
        }
    }

    private List<String> extractExclusions(Dependency dep) {
        if (dep == null || dep.getExclusions() == null || dep.getExclusions().isEmpty()) {
            return List.of();
        }
        return dep.getExclusions().stream()
                .map(ex -> ex.getGroupId() + ":" + ex.getArtifactId())
                .sorted()
                .toList();
    }

    private ArtifactCoordinate toCoordinate(Artifact artifact) {
        return new ArtifactCoordinate(
                artifact.getGroupId(),
                artifact.getArtifactId(),
                artifact.getExtension(),
                artifact.getClassifier(),
                artifact.getVersion()
        );
    }

    private List<String> append(List<String> path, String element) {
        List<String> copy = new ArrayList<>(path.size() + 1);
        copy.addAll(path);
        copy.add(element);
        return copy;
    }

    private String nonNullOr(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }

    private String sanitizeMessage(String message) {
        if (message == null || message.isBlank()) {
            return "Unknown resolution error";
        }
        return CREDENTIAL_URL_PATTERN.matcher(message).replaceAll("$1***:***@");
    }

    private static final class MutableNode {
        final String id;
        final ArtifactCoordinate coordinate;
        final String scope;
        final boolean optional;
        int depth;
        boolean resolved;
        final Set<List<String>> paths = new LinkedHashSet<>();
        final String managedByVersion;

        MutableNode(
                String id,
                ArtifactCoordinate coordinate,
                String scope,
                boolean optional,
                int depth,
                boolean resolved,
                String managedByVersion
        ) {
            this.id = id;
            this.coordinate = coordinate;
            this.scope = scope;
            this.optional = optional;
            this.depth = depth;
            this.resolved = resolved;
            this.managedByVersion = managedByVersion;
        }

        DependencyGraphNode toImmutable() {
            return new DependencyGraphNode(
                    id,
                    coordinate,
                    scope,
                    optional,
                    depth,
                    resolved,
                    List.copyOf(paths),
                    managedByVersion
            );
        }
    }
}
