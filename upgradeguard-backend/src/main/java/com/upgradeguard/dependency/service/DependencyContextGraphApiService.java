package com.upgradeguard.dependency.service;

import com.upgradeguard.dependency.discovery.BuildContextGenerationResult;
import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyDiscoveryService;
import com.upgradeguard.dependency.discovery.DependencyFileRole;
import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;
import com.upgradeguard.dependency.discovery.GeneratedBuildContext;
import com.upgradeguard.dependency.discovery.MavenBuildContext;
import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenProfileActivationEvaluator;
import com.upgradeguard.dependency.discovery.MavenProfileDefinition;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import com.upgradeguard.dependency.dto.BuildContextGenerationResponse;
import com.upgradeguard.dependency.dto.BuildContextRequest;
import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.dto.ContextGraphResponse;
import com.upgradeguard.dependency.dto.DependencyGraphRequest;
import com.upgradeguard.dependency.dto.DependencyGraphResponse;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.GeneratedContextResponse;
import com.upgradeguard.dependency.dto.GraphEdgeResponse;
import com.upgradeguard.dependency.dto.GraphNodeResponse;
import com.upgradeguard.dependency.dto.GraphSummaryResponse;
import com.upgradeguard.dependency.dto.ModuleGraphResponse;
import com.upgradeguard.dependency.dto.OperatingSystemInput;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.dependency.dto.UnresolvedArtifactResponse;
import com.upgradeguard.dependency.dto.VersionConflictResponse;
import com.upgradeguard.dependency.graph.ContextDependencyGraph;
import com.upgradeguard.dependency.graph.ContextDependencyGraphService;
import com.upgradeguard.dependency.graph.DependencyGraphEdge;
import com.upgradeguard.dependency.graph.DependencyGraphNode;
import com.upgradeguard.dependency.graph.MavenResolverConfiguration;
import com.upgradeguard.dependency.graph.ModuleDependencyGraph;
import com.upgradeguard.dependency.graph.UnresolvedArtifact;
import com.upgradeguard.dependency.graph.VersionConflict;
import com.upgradeguard.github.dto.RepositorySnapshot;
import com.upgradeguard.github.service.GitHubService;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Orchestrates Part 1 build-context generation and context-specific dependency graph
 * resolution behind stable REST API DTOs.
 */
@Service
public class DependencyContextGraphApiService {

    private static final String DEFAULT_JDK_VERSION = "21";
    private static final Pattern CREDENTIAL_URL_PATTERN =
            Pattern.compile("(https?://)[^/@\\s]+:[^/@\\s]+@");
    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._\\-]+");

    private final DependencyDiscoveryService dependencyDiscoveryService;
    private final GitHubService gitHubService;
    private final MavenProfileDiscovery profileDiscovery;
    private final MavenProfileActivationEvaluator activationEvaluator;
    private final MavenBuildContextGenerator contextGenerator;
    private final ContextDependencyGraphService graphService;

    public DependencyContextGraphApiService(
            DependencyDiscoveryService dependencyDiscoveryService,
            GitHubService gitHubService,
            MavenProfileDiscovery profileDiscovery,
            MavenProfileActivationEvaluator activationEvaluator,
            MavenBuildContextGenerator contextGenerator,
            ContextDependencyGraphService graphService
    ) {
        this.dependencyDiscoveryService = dependencyDiscoveryService;
        this.gitHubService = gitHubService;
        this.profileDiscovery = profileDiscovery;
        this.activationEvaluator = activationEvaluator;
        this.contextGenerator = contextGenerator;
        this.graphService = graphService;
    }

    public BuildContextGenerationResponse generateContexts(BuildContextRequest request)
            throws IOException, InterruptedException {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }

        ResolvedProjectInput projectInput = resolveProjectInput(
                request.repositoryUrl(),
                request.buildFiles()
        );
        int maxContexts = normalizeMaxContexts(request.maxContexts());
        Path projectDirectory = parseOptionalPath(request.projectDirectory(), "projectDirectory");

        List<MavenProfileDefinition> profiles =
                profileDiscovery.discover(projectInput.buildFiles());

        BuildContextGenerationResult generationResult = buildContexts(
                profiles,
                projectDirectory,
                maxContexts,
                request.jdkVersions(),
                request.operatingSystems(),
                request.userProperties(),
                request.explicitlyActiveProfiles(),
                request.explicitlyInactiveProfiles()
        );

        List<GeneratedContextResponse> contexts = generationResult.contexts().stream()
                .map(this::toGeneratedContextResponse)
                .toList();

        List<DiagnosticResponse> diagnostics = generationResult.diagnostics().stream()
                .map(this::toDiagnosticResponse)
                .toList();

        return new BuildContextGenerationResponse(
                projectInput.projectInfo(),
                profiles,
                contexts,
                generationResult.maxContextsLimit(),
                generationResult.truncated(),
                diagnostics
        );
    }

    public DependencyGraphResponse resolveGraphs(DependencyGraphRequest request)
            throws IOException, InterruptedException {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }

        ResolvedProjectInput projectInput = resolveProjectInput(
                request.repositoryUrl(),
                request.buildFiles()
        );
        int maxContexts = normalizeMaxContexts(request.maxContexts());
        Path projectDirectory = parseOptionalPath(request.projectDirectory(), "projectDirectory");
        MavenResolverConfiguration resolverConfig = resolveResolverConfig(
                request.offline(),
                request.localRepositoryPath()
        );

        List<MavenProfileDefinition> profiles =
                profileDiscovery.discover(projectInput.buildFiles());

        BuildContextGenerationResult generationResult = buildContexts(
                profiles,
                projectDirectory,
                maxContexts,
                request.jdkVersions(),
                request.operatingSystems(),
                request.userProperties(),
                request.explicitlyActiveProfiles(),
                request.explicitlyInactiveProfiles()
        );

        List<ContextGraphResponse> contextResponses = new ArrayList<>();
        List<DiagnosticResponse> topLevelDiagnostics = new ArrayList<>(
                generationResult.diagnostics().stream().map(this::toDiagnosticResponse).toList()
        );

        int totalModules = 0;
        int completeGraphs = 0;
        int partialGraphs = 0;
        int failedGraphs = 0;

        for (GeneratedBuildContext generatedContext : generationResult.contexts()) {
            ContextDependencyGraph resolved = graphService.resolveGraphForContext(
                    projectInput.buildFiles(),
                    generatedContext,
                    resolverConfig
            );

            List<ModuleGraphResponse> moduleResponses = new ArrayList<>();
            for (ModuleDependencyGraph module : resolved.moduleGraphs()) {
                String moduleStatus = classifyModuleStatus(module);
                totalModules++;
                switch (moduleStatus) {
                    case "COMPLETE" -> completeGraphs++;
                    case "PARTIAL" -> partialGraphs++;
                    default -> failedGraphs++;
                }
                moduleResponses.add(toModuleGraphResponse(module, moduleStatus));
            }

            String contextStatus = classifyContextStatus(resolved.complete(), moduleResponses);
            MavenBuildContext ctx = generatedContext.context();

            contextResponses.add(new ContextGraphResponse(
                    generatedContext.contextId(),
                    ctx.jdkVersion(),
                    toOsInput(ctx),
                    ctx.userProperties(),
                    generatedContext.activeProfileIds(),
                    generatedContext.inactiveProfileIds(),
                    resolved.complete(),
                    contextStatus,
                    List.copyOf(moduleResponses),
                    resolved.diagnostics().stream().map(this::toDiagnosticResponse).toList()
            ));
        }

        GraphSummaryResponse summary = new GraphSummaryResponse(
                contextResponses.size(),
                totalModules,
                completeGraphs,
                partialGraphs,
                failedGraphs
        );

        return new DependencyGraphResponse(
                projectInput.projectInfo(),
                summary,
                generationResult.maxContextsLimit(),
                generationResult.truncated(),
                List.copyOf(contextResponses),
                List.copyOf(topLevelDiagnostics)
        );
    }

    private ResolvedProjectInput resolveProjectInput(
            String repositoryUrl,
            List<BuildFileInput> buildFiles
    ) throws IOException, InterruptedException {
        boolean hasRepoUrl = repositoryUrl != null && !repositoryUrl.isBlank();
        boolean hasBuildFiles = buildFiles != null && !buildFiles.isEmpty();

        if (!hasRepoUrl && !hasBuildFiles) {
            throw new IllegalArgumentException(
                    "Either repositoryUrl or a non-empty buildFiles list is required."
            );
        }

        if (hasBuildFiles) {
            List<BuildFileContent> contents = new ArrayList<>();
            for (BuildFileInput input : buildFiles) {
                validateRelativePomPath(input.filePath());
                Path normalized = Path.of(input.filePath()).normalize();
                String fileName = normalized.getFileName().toString();
                if (!"pom.xml".equals(fileName)) {
                    throw new IllegalArgumentException(
                            "Only Maven pom.xml files are supported in buildFiles: " + input.filePath()
                    );
                }
                String pathStr = normalized.toString().replace('\\', '/');
                DependencyFileRole role = "pom.xml".equals(pathStr)
                        ? DependencyFileRole.ROOT_BUILD
                        : DependencyFileRole.MODULE_BUILD;
                contents.add(new BuildFileContent(
                        fileName,
                        pathStr,
                        BuildTool.MAVEN,
                        role,
                        input.content()
                ));
            }
            ProjectInfoResponse info = new ProjectInfoResponse(
                    hasRepoUrl ? sanitize(repositoryUrl) : null,
                    null
            );
            return new ResolvedProjectInput(info, List.copyOf(contents));
        }

        String sanitizedUrl = sanitize(repositoryUrl.trim());
        RepositorySnapshot snapshot = gitHubService.getRepositorySnapshot(repositoryUrl.trim());
        List<BuildFileContent> discoveredFiles =
                dependencyDiscoveryService.discoverBuildFiles(repositoryUrl.trim());
        if (discoveredFiles.isEmpty()) {
            throw new IllegalArgumentException(
                    "No Maven build files were found in repository: " + sanitizedUrl
            );
        }
        ProjectInfoResponse info = new ProjectInfoResponse(
                sanitizedUrl,
                snapshot == null ? null : snapshot.commitSha()
        );
        return new ResolvedProjectInput(info, List.copyOf(discoveredFiles));
    }

    private BuildContextGenerationResult buildContexts(
            List<MavenProfileDefinition> profiles,
            Path projectDirectory,
            int maxContexts,
            List<String> jdkVersions,
            List<OperatingSystemInput> operatingSystems,
            Map<String, String> userProperties,
            Set<String> explicitlyActiveProfiles,
            Set<String> explicitlyInactiveProfiles
    ) {
        boolean hasExplicitTargets =
                (jdkVersions != null && !jdkVersions.isEmpty())
                        || (operatingSystems != null && !operatingSystems.isEmpty())
                        || (userProperties != null && !userProperties.isEmpty())
                        || (explicitlyActiveProfiles != null && !explicitlyActiveProfiles.isEmpty())
                        || (explicitlyInactiveProfiles != null && !explicitlyInactiveProfiles.isEmpty());

        if (!hasExplicitTargets) {
            return contextGenerator.generate(profiles, projectDirectory, maxContexts);
        }

        List<String> jdks = (jdkVersions == null || jdkVersions.isEmpty())
                ? List.of(DEFAULT_JDK_VERSION)
                : jdkVersions.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (jdks.isEmpty()) {
            jdks = List.of(DEFAULT_JDK_VERSION);
        }

        List<OperatingSystemInput> osList = (operatingSystems == null || operatingSystems.isEmpty())
                ? List.of(new OperatingSystemInput(null, null, null, null))
                : operatingSystems;

        Map<String, String> safeUserProps = sanitizeProperties(userProperties);
        Set<String> activeOverrides = explicitlyActiveProfiles == null
                ? Set.of()
                : Set.copyOf(explicitlyActiveProfiles);
        Set<String> inactiveOverrides = explicitlyInactiveProfiles == null
                ? Set.of()
                : Set.copyOf(explicitlyInactiveProfiles);

        Map<String, GeneratedBuildContext> deduplicated = new LinkedHashMap<>();
        List<DiscoveryDiagnostic> diagnostics = new ArrayList<>();
        boolean truncated = false;

        for (String jdk : jdks) {
            for (OperatingSystemInput os : osList) {
                String osName = os.name();
                if ((osName == null || osName.isBlank()) && os.family() != null && !os.family().isBlank()) {
                    osName = defaultOsNameForFamily(os.family());
                }

                MavenBuildContext context = new MavenBuildContext(
                        jdk,
                        osName,
                        os.family(),
                        os.arch(),
                        os.version(),
                        Map.of(),
                        safeUserProps,
                        projectDirectory,
                        activeOverrides,
                        inactiveOverrides
                );

                GeneratedBuildContext evaluated = evaluateTargetContext(
                        context,
                        profiles,
                        "explicit-target",
                        diagnostics
                );
                if (evaluated == null) {
                    continue;
                }

                String key = deduplicationKey(evaluated);
                if (deduplicated.containsKey(key)) {
                    continue;
                }

                if (deduplicated.size() >= maxContexts) {
                    truncated = true;
                    diagnostics.add(new DiscoveryDiagnostic(
                            "project",
                            "WARNING",
                            "Targeted context generation reached maxContexts limit ("
                                    + maxContexts
                                    + "). Additional contexts were omitted."
                    ));
                    break;
                }

                String contextId = "ctx-" + (deduplicated.size() + 1);
                deduplicated.put(key, new GeneratedBuildContext(
                        contextId,
                        evaluated.context(),
                        evaluated.activeProfileIds(),
                        evaluated.inactiveProfileIds(),
                        evaluated.rationale()
                ));
            }
            if (truncated) {
                break;
            }
        }

        return new BuildContextGenerationResult(
                List.copyOf(deduplicated.values()),
                List.copyOf(diagnostics),
                maxContexts,
                truncated
        );
    }

    private GeneratedBuildContext evaluateTargetContext(
            MavenBuildContext context,
            List<MavenProfileDefinition> profiles,
            String rationale,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        try {
            Set<MavenProfileDefinition> active = activationEvaluator.evaluate(profiles, context);
            Set<String> activeIds = new TreeSet<>();
            for (MavenProfileDefinition profile : active) {
                activeIds.add(profile.profileId());
            }
            Set<String> inactiveIds = new TreeSet<>();
            for (MavenProfileDefinition profile : profiles) {
                if (!activeIds.contains(profile.profileId())) {
                    inactiveIds.add(profile.profileId());
                }
            }
            return new GeneratedBuildContext(null, context, activeIds, inactiveIds, rationale);
        } catch (IllegalArgumentException e) {
            diagnostics.add(new DiscoveryDiagnostic(
                    "project",
                    "WARNING",
                    "Skipped targeted context due to unsupported activation condition: "
                            + sanitize(e.getMessage())
            ));
            return null;
        }
    }

    private MavenResolverConfiguration resolveResolverConfig(
            Boolean offlineFlag,
            String localRepositoryPath
    ) {
        boolean hasLocalPath = localRepositoryPath != null && !localRepositoryPath.isBlank();
        Path repoPath;
        if (hasLocalPath) {
            Path raw = Path.of(localRepositoryPath.trim());
            if (Files.isSymbolicLink(raw)) {
                throw new IllegalArgumentException(
                        "localRepositoryPath must not be a symbolic link."
                );
            }
            repoPath = raw.toAbsolutePath().normalize();
            String lower = repoPath.toString().toLowerCase(java.util.Locale.ROOT).replace('\\', '/');
            String rootRelative = lower.matches("^[a-z]:/.*") ? lower.substring(2) : lower;
            if (lower.contains("docker.sock") || lower.contains("podman.sock") || lower.contains("containerd.sock")
                    || "/".equals(rootRelative) || rootRelative.startsWith("/etc") || rootRelative.startsWith("/proc")
                    || rootRelative.startsWith("/sys") || rootRelative.startsWith("/root")
                    || rootRelative.startsWith("/var/run") || rootRelative.startsWith("/dev")) {
                throw new IllegalArgumentException("localRepositoryPath points to a forbidden host location.");
            }
            if (!Files.exists(repoPath, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || !Files.isDirectory(repoPath, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException(
                        "localRepositoryPath does not exist or is not a directory: " + repoPath
                );
            }
            try {
                repoPath = repoPath.toRealPath();
            } catch (IOException e) {
                throw new IllegalArgumentException("localRepositoryPath could not be canonicalized.");
            }
        } else {
            repoPath = Path.of(System.getProperty("user.home"), ".m2", "repository")
                    .toAbsolutePath().normalize();
        }

        boolean offline = offlineFlag != null ? offlineFlag : hasLocalPath;
        return offline
                ? MavenResolverConfiguration.offline(repoPath)
                : MavenResolverConfiguration.mavenCentral(repoPath);
    }

    private String classifyModuleStatus(ModuleDependencyGraph module) {
        if (module.complete()) {
            return "COMPLETE";
        }
        boolean hasResolvedNode = module.nodes().stream().anyMatch(DependencyGraphNode::resolved);
        return hasResolvedNode ? "PARTIAL" : "FAILED";
    }

    private String classifyContextStatus(boolean complete, List<ModuleGraphResponse> modules) {
        if (complete) {
            return "COMPLETE";
        }
        boolean anyUsable = modules.stream()
                .anyMatch(m -> "COMPLETE".equals(m.resolutionStatus())
                        || "PARTIAL".equals(m.resolutionStatus()));
        return anyUsable ? "PARTIAL" : "FAILED";
    }

    private GeneratedContextResponse toGeneratedContextResponse(GeneratedBuildContext generated) {
        MavenBuildContext ctx = generated.context();
        return new GeneratedContextResponse(
                generated.contextId(),
                ctx.jdkVersion(),
                toOsInput(ctx),
                ctx.userProperties(),
                ctx.systemProperties(),
                generated.activeProfileIds(),
                generated.inactiveProfileIds(),
                generated.rationale()
        );
    }

    private ModuleGraphResponse toModuleGraphResponse(
            ModuleDependencyGraph module,
            String resolutionStatus
    ) {
        return new ModuleGraphResponse(
                module.moduleCoordinates(),
                module.sourceFile(),
                module.complete(),
                resolutionStatus,
                module.nodes().stream().map(this::toNodeResponse).toList(),
                module.edges().stream().map(this::toEdgeResponse).toList(),
                module.versionConflicts().stream().map(this::toConflictResponse).toList(),
                module.unresolvedArtifacts().stream().map(this::toUnresolvedResponse).toList(),
                module.diagnostics().stream().map(this::toDiagnosticResponse).toList()
        );
    }

    private GraphNodeResponse toNodeResponse(DependencyGraphNode node) {
        return new GraphNodeResponse(
                node.id(),
                node.coordinate().groupId(),
                node.coordinate().artifactId(),
                node.coordinate().extension(),
                node.coordinate().classifier(),
                node.coordinate().version(),
                node.scope(),
                node.optional(),
                node.depth(),
                node.resolved(),
                node.paths(),
                node.managedByVersion()
        );
    }

    private GraphEdgeResponse toEdgeResponse(DependencyGraphEdge edge) {
        return new GraphEdgeResponse(
                edge.from(),
                edge.to(),
                edge.scope(),
                edge.optional(),
                edge.exclusions(),
                edge.declaredVersion(),
                edge.mediated()
        );
    }

    private VersionConflictResponse toConflictResponse(VersionConflict conflict) {
        return new VersionConflictResponse(
                conflict.versionlessKey(),
                conflict.selectedVersion(),
                conflict.overriddenVersion(),
                conflict.reason(),
                conflict.winningPath(),
                conflict.overriddenPath()
        );
    }

    private UnresolvedArtifactResponse toUnresolvedResponse(UnresolvedArtifact unresolved) {
        return new UnresolvedArtifactResponse(
                unresolved.coordinates(),
                unresolved.requestedBy(),
                sanitize(unresolved.reason())
        );
    }

    private DiagnosticResponse toDiagnosticResponse(DiscoveryDiagnostic diagnostic) {
        return new DiagnosticResponse(
                diagnostic.sourceFile(),
                diagnostic.severity(),
                sanitize(diagnostic.message())
        );
    }

    private OperatingSystemInput toOsInput(MavenBuildContext ctx) {
        if (ctx.osName() == null && ctx.osFamily() == null
                && ctx.osArch() == null && ctx.osVersion() == null) {
            return null;
        }
        return new OperatingSystemInput(
                ctx.osName(),
                ctx.osFamily(),
                ctx.osArch(),
                ctx.osVersion()
        );
    }

    private Map<String, String> sanitizeProperties(Map<String, String> properties) {
        if (properties == null || properties.isEmpty()) {
            return Map.of();
        }
        Map<String, String> clean = new TreeMap<>();
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                clean.put(entry.getKey(), entry.getValue());
            }
        }
        return Map.copyOf(clean);
    }

    private void validateRelativePomPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new IllegalArgumentException("filePath must not be blank.");
        }
        Path path;
        try {
            path = Path.of(rawPath).normalize();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid filePath: " + rawPath, e);
        }
        if (path.isAbsolute() || path.startsWith("..") || path.getFileName() == null) {
            throw new IllegalArgumentException(
                    "filePath must be a safe relative path: " + rawPath
            );
        }
    }

    private Path parseOptionalPath(String rawPath, String fieldName) {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        try {
            return Path.of(rawPath.trim()).toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid " + fieldName + ": " + rawPath, e);
        }
    }

    private int normalizeMaxContexts(Integer maxContexts) {
        if (maxContexts == null) {
            return MavenBuildContextGenerator.DEFAULT_MAX_CONTEXTS;
        }
        if (maxContexts < 1 || maxContexts > MavenBuildContextGenerator.DEFAULT_MAX_CONTEXTS) {
            throw new IllegalArgumentException(
                    "maxContexts must be between 1 and "
                            + MavenBuildContextGenerator.DEFAULT_MAX_CONTEXTS
            );
        }
        return maxContexts;
    }

    private String defaultOsNameForFamily(String family) {
        return switch (family.toLowerCase(Locale.ROOT)) {
            case "unix" -> "Linux";
            case "windows" -> "Windows 11";
            case "mac" -> "Mac OS X";
            default -> null;
        };
    }

    private String deduplicationKey(GeneratedBuildContext generated) {
        MavenBuildContext ctx = generated.context();
        return String.join(
                "|",
                Objects.toString(ctx.jdkVersion(), ""),
                Objects.toString(ctx.osFamily(), ""),
                Objects.toString(ctx.osName(), ""),
                Objects.toString(ctx.osArch(), ""),
                Objects.toString(ctx.osVersion(), ""),
                new TreeMap<>(ctx.systemProperties()).toString(),
                new TreeMap<>(ctx.userProperties()).toString(),
                generated.activeProfileIds().toString(),
                generated.inactiveProfileIds().toString()
        );
    }

    public static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return message;
        }
        String redacted = CREDENTIAL_URL_PATTERN.matcher(message).replaceAll("$1***:***@");
        return BEARER_PATTERN.matcher(redacted).replaceAll("$1***");
    }

    private record ResolvedProjectInput(
            ProjectInfoResponse projectInfo,
            List<BuildFileContent> buildFiles
    ) {
    }
}
