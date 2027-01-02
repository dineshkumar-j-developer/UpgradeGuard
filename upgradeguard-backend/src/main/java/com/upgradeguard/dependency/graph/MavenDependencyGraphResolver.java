package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;
import com.upgradeguard.dependency.discovery.EffectiveModelBundle;
import com.upgradeguard.dependency.discovery.MavenBuildContext;
import org.apache.maven.model.Model;
import org.apache.maven.repository.internal.MavenRepositorySystemUtils;
import org.eclipse.aether.ConfigurationProperties;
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
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.supplier.RepositorySystemSupplier;
import org.eclipse.aether.transfer.ArtifactNotFoundException;
import org.eclipse.aether.transfer.ArtifactTransferException;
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
    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._\\-]+");
    private static final Pattern HTTP_AUTH_FAILURE_PATTERN = Pattern.compile(
            "(?i)\\b(?:http(?:\\s+status(?:\\s+code)?)?|status(?:\\s+code)?|code|error|returned)\\s*[:=]?\\s*(401|403)\\b|\\((401|403)\\)"
    );
    private static final Pattern HTTP_UNAVAILABLE_PATTERN = Pattern.compile(
            "(?i)\\b(?:http(?:\\s+status(?:\\s+code)?)?|status(?:\\s+code)?|code|error|returned)\\s*[:=]?\\s*(500|502|503|504)\\b|\\((500|502|503|504)\\)"
    );
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 10_000;
    private static final int DEFAULT_REQUEST_TIMEOUT_MS = 30_000;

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

    /**
     * Resolves a single Maven artifact (e.g., an original or upgraded dependency JAR)
     * using the existing Eclipse Aether {@link RepositorySystem}.
     *
     * <p>Checks the configured local Maven repository first and validates the resulting file.
     * In offline mode, never attempts remote downloads. In online mode, downloads from the
     * configured remote repositories and caches into {@code config.localRepositoryPath()}.
     * Never substitutes a different artifact version.
     */
    public ArtifactResolutionResult resolveArtifact(
            ArtifactCoordinate coordinate,
            MavenResolverConfiguration config
    ) {
        if (coordinate == null
                || coordinate.groupId() == null || coordinate.groupId().isBlank()
                || coordinate.artifactId() == null || coordinate.artifactId().isBlank()
                || coordinate.version() == null || coordinate.version().isBlank()) {
            return ArtifactResolutionResult.failed(
                    coordinate,
                    ArtifactResolutionFailureCategory.INVALID_ARTIFACT,
                    "Artifact groupId, artifactId, and version are required."
            );
        }
        if (config == null || config.localRepositoryPath() == null) {
            return ArtifactResolutionResult.failed(
                    coordinate,
                    ArtifactResolutionFailureCategory.INVALID_ARTIFACT,
                    "Local Maven repository path is required."
            );
        }

        String ext = coordinate.extension().toLowerCase(java.util.Locale.ROOT);
        if (!"jar".equals(ext) && !"pom".equals(ext) && !"war".equals(ext) && !"zip".equals(ext)) {
            return ArtifactResolutionResult.failed(
                    coordinate,
                    ArtifactResolutionFailureCategory.UNSUPPORTED_FORMAT,
                    "Unsupported artifact extension: " + coordinate.extension()
            );
        }

        // Check local repository first using standard Maven layout so cached artifacts
        // are reused immediately without remote network calls.
        java.nio.file.Path localPath = localArtifactPath(config.localRepositoryPath(), coordinate);
        if (java.nio.file.Files.isRegularFile(localPath)) {
            ArtifactResolutionFailureCategory validationErr = validateResolvedFile(localPath, ext);
            if (validationErr == ArtifactResolutionFailureCategory.NONE) {
                return ArtifactResolutionResult.resolvedLocal(coordinate, localPath);
            }
            return ArtifactResolutionResult.failed(
                    coordinate,
                    validationErr,
                    "Local cached artifact failed validation (" + validationErr + "): " + localPath.getFileName()
            );
        }

        if (config.offline()) {
            return ArtifactResolutionResult.failed(
                    coordinate,
                    ArtifactResolutionFailureCategory.OFFLINE_MISSING,
                    "Artifact " + coordinate.coordinates() + " is not present in local repository (offline mode)."
            );
        }

        List<RemoteRepository> remoteRepositories = buildRemoteRepositories(config);
        if (remoteRepositories.isEmpty()) {
            return ArtifactResolutionResult.failed(
                    coordinate,
                    ArtifactResolutionFailureCategory.REPOSITORY_UNAVAILABLE,
                    "No remote Maven repositories are configured for online resolution of "
                            + coordinate.coordinates() + "."
            );
        }

        DefaultRepositorySystemSession session = createSession(null, config);
        session.setConfigProperty(ConfigurationProperties.CONNECT_TIMEOUT, DEFAULT_CONNECT_TIMEOUT_MS);
        session.setConfigProperty(ConfigurationProperties.REQUEST_TIMEOUT, DEFAULT_REQUEST_TIMEOUT_MS);

        Artifact requestedArtifact = new DefaultArtifact(
                coordinate.groupId(),
                coordinate.artifactId(),
                coordinate.classifier(),
                coordinate.extension(),
                coordinate.version()
        );
        ArtifactRequest request = new ArtifactRequest(requestedArtifact, remoteRepositories, null);

        try {
            ArtifactResult result = repositorySystem.resolveArtifact(session, request);
            if (result == null || !result.isResolved() || result.getArtifact() == null
                    || result.getArtifact().getFile() == null) {
                return ArtifactResolutionResult.failed(
                        coordinate,
                        ArtifactResolutionFailureCategory.NOT_FOUND,
                        "Artifact " + coordinate.coordinates() + " could not be resolved."
                );
            }

            Artifact resolved = result.getArtifact();
            if (!coordinate.groupId().equals(resolved.getGroupId())
                    || !coordinate.artifactId().equals(resolved.getArtifactId())
                    || !coordinate.version().equals(resolved.getVersion())) {
                return ArtifactResolutionResult.failed(
                        coordinate,
                        ArtifactResolutionFailureCategory.VERSION_MISMATCH,
                        "Resolved artifact coordinates " + resolved + " do not match requested "
                                + coordinate.coordinates() + "; substitution is forbidden."
                );
            }

            java.nio.file.Path resolvedPath = resolved.getFile().toPath().toAbsolutePath().normalize();
            ArtifactResolutionFailureCategory validationErr = validateResolvedFile(resolvedPath, ext);
            if (validationErr != ArtifactResolutionFailureCategory.NONE) {
                return ArtifactResolutionResult.failed(
                        coordinate,
                        validationErr,
                        "Downloaded artifact failed validation (" + validationErr + "): "
                                + coordinate.coordinates()
                );
            }

            return ArtifactResolutionResult.resolvedRemote(coordinate, resolvedPath);
        } catch (ArtifactResolutionException e) {
            ArtifactResolutionFailureCategory category = classifyResolutionFailure(e);
            String safeMessage = sanitizeMessage(rootCauseMessage(e));
            return ArtifactResolutionResult.failed(coordinate, category, safeMessage);
        } catch (RuntimeException e) {
            return ArtifactResolutionResult.failed(
                    coordinate,
                    ArtifactResolutionFailureCategory.UNKNOWN,
                    sanitizeMessage(e.getMessage())
            );
        }
    }

    private java.nio.file.Path localArtifactPath(java.nio.file.Path localRepoRoot, ArtifactCoordinate coord) {
        String fileName = coord.classifier().isEmpty()
                ? coord.artifactId() + "-" + coord.version() + "." + coord.extension()
                : coord.artifactId() + "-" + coord.version() + "-" + coord.classifier() + "." + coord.extension();
        return localRepoRoot
                .resolve(coord.groupId().replace('.', '/'))
                .resolve(coord.artifactId())
                .resolve(coord.version())
                .resolve(fileName)
                .toAbsolutePath()
                .normalize();
    }

    private ArtifactResolutionFailureCategory validateResolvedFile(java.nio.file.Path path, String ext) {
        if (!java.nio.file.Files.isRegularFile(path)) {
            return ArtifactResolutionFailureCategory.INVALID_ARTIFACT;
        }
        try {
            if (java.nio.file.Files.size(path) <= 0) {
                return ArtifactResolutionFailureCategory.CORRUPTED_JAR;
            }
        } catch (java.io.IOException e) {
            return ArtifactResolutionFailureCategory.INVALID_ARTIFACT;
        }
        if ("jar".equals(ext) || "war".equals(ext) || "zip".equals(ext)) {
            try (java.util.jar.JarFile ignored = new java.util.jar.JarFile(path.toFile())) {
                return ArtifactResolutionFailureCategory.NONE;
            } catch (java.io.IOException e) {
                return ArtifactResolutionFailureCategory.CORRUPTED_JAR;
            }
        }
        return ArtifactResolutionFailureCategory.NONE;
    }

    ArtifactResolutionFailureCategory classifyResolutionFailure(ArtifactResolutionException e) {
        Throwable cursor = e;
        boolean sawNotFound = false;
        while (cursor != null) {
            if (cursor instanceof ArtifactNotFoundException) {
                sawNotFound = true;
                cursor = cursor.getCause();
                continue;
            }
            if (cursor instanceof java.net.SocketTimeoutException
                    || cursor instanceof java.util.concurrent.TimeoutException) {
                return ArtifactResolutionFailureCategory.TIMEOUT;
            }
            if (cursor instanceof java.net.UnknownHostException
                    || cursor instanceof java.net.ConnectException
                    || cursor instanceof java.net.NoRouteToHostException) {
                return ArtifactResolutionFailureCategory.NETWORK_UNAVAILABLE;
            }
            String msg = cursor.getMessage() == null ? "" : cursor.getMessage().toLowerCase(java.util.Locale.ROOT);
            if (cursor instanceof ArtifactTransferException) {
                if (HTTP_AUTH_FAILURE_PATTERN.matcher(msg).find()
                        || msg.contains("unauthorized")
                        || msg.contains("forbidden")
                        || msg.contains("authentication")) {
                    return ArtifactResolutionFailureCategory.AUTHENTICATION_FAILED;
                }
                if (HTTP_UNAVAILABLE_PATTERN.matcher(msg).find()) {
                    return ArtifactResolutionFailureCategory.REPOSITORY_UNAVAILABLE;
                }
                if (msg.contains("timeout") || msg.contains("timed out")) {
                    return ArtifactResolutionFailureCategory.TIMEOUT;
                }
            }
            if (HTTP_AUTH_FAILURE_PATTERN.matcher(msg).find()
                    || msg.contains("unauthorized")
                    || msg.contains("forbidden")) {
                return ArtifactResolutionFailureCategory.AUTHENTICATION_FAILED;
            }
            if (msg.contains("timed out") || msg.contains("timeout")) {
                return ArtifactResolutionFailureCategory.TIMEOUT;
            }
            cursor = cursor.getCause();
        }
        if (sawNotFound) {
            return ArtifactResolutionFailureCategory.NOT_FOUND;
        }
        return ArtifactResolutionFailureCategory.UNKNOWN;
    }

    private String rootCauseMessage(Throwable t) {
        if (t == null) {
            return "Unknown resolution error";
        }
        if (t.getMessage() != null && !t.getMessage().isBlank()) {
            return t.getMessage();
        }
        Throwable cause = t.getCause();
        return cause != null && cause.getMessage() != null ? cause.getMessage() : "Unknown resolution error";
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
        String redacted = CREDENTIAL_URL_PATTERN.matcher(message).replaceAll("$1***:***@");
        return BEARER_PATTERN.matcher(redacted).replaceAll("$1***");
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
