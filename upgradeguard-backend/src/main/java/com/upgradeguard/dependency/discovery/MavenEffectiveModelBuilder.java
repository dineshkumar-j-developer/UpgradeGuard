package com.upgradeguard.dependency.discovery;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.InputSource;
import org.apache.maven.model.Model;
import org.apache.maven.model.Profile;
import org.apache.maven.model.building.DefaultModelBuilderFactory;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingException;
import org.apache.maven.model.building.ModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingResult;
import org.apache.maven.model.resolution.ModelResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

@Component
public class MavenEffectiveModelBuilder {

    private final MavenProfileDiscovery profileDiscovery;
    private final MavenProfileActivationEvaluator profileActivationEvaluator;

    public MavenEffectiveModelBuilder() {
        this(
                new MavenProfileDiscovery(),
                new MavenProfileActivationEvaluator()
        );
    }

    @Autowired
    public MavenEffectiveModelBuilder(
            MavenProfileDiscovery profileDiscovery,
            MavenProfileActivationEvaluator profileActivationEvaluator
    ) {
        this.profileDiscovery = Objects.requireNonNull(
                profileDiscovery,
                "profileDiscovery must not be null"
        );
        this.profileActivationEvaluator = Objects.requireNonNull(
                profileActivationEvaluator,
                "profileActivationEvaluator must not be null"
        );
    }

    public List<DependencyDeclaration> build(
            List<BuildFileContent> buildFiles
    ) throws IOException {
        return build(buildFiles, null);
    }

    public List<DependencyDeclaration> build(
            List<BuildFileContent> buildFiles,
            MavenBuildContext context
    ) throws IOException {

        Path temporaryRepository =
                Files.createTempDirectory("upgradeguard-repository-");

        try {
            List<BuildFileContent> mavenPoms =
                    stageMavenPoms(buildFiles, temporaryRepository);

            List<DependencyDeclaration> allDependencies =
                    new ArrayList<>();

            try (MavenCentralModelResolver resolver =
                         new MavenCentralModelResolver()) {

                for (BuildFileContent buildFile : mavenPoms) {

                    Path pomFile = temporaryRepository.resolve(
                            Path.of(buildFile.filePath()).normalize()
                    );

                    DependencyDiscoveryResult result = buildPomWithDiagnostics(
                            pomFile.toFile(),
                            buildFile.content(),
                            buildFile.filePath(),
                            resolver,
                            context
                    );

                    allDependencies.addAll(result.dependencies());
                }
            }

            return allDependencies;

        } finally {
            deleteDirectory(temporaryRepository);
        }
    }

    // Retained for individual POM tests and standalone parsing.
    public List<DependencyDeclaration> build(
            String xmlContent,
            String sourceFile
    ) throws IOException {
        return build(xmlContent, sourceFile, null);
    }

    public List<DependencyDeclaration> build(
            String xmlContent,
            String sourceFile,
            MavenBuildContext context
    ) throws IOException {
        return buildWithDiagnostics(xmlContent, sourceFile, context)
                .dependencies();
    }

    public DependencyDiscoveryResult buildWithDiagnostics(
            String xmlContent,
            String sourceFile,
            MavenBuildContext context
    ) throws IOException {

        File temporaryPom = File.createTempFile(
                "upgradeguard-",
                ".pom"
        );

        try {
            Files.writeString(temporaryPom.toPath(), xmlContent);

            try (MavenCentralModelResolver resolver =
                         new MavenCentralModelResolver()) {

                return buildPomWithDiagnostics(
                        temporaryPom,
                        xmlContent,
                        sourceFile,
                        resolver,
                        context
                );
            }

        } finally {
            Files.deleteIfExists(temporaryPom.toPath());
        }
    }

    public DependencyDiscoveryResult buildWithDiagnostics(
            List<BuildFileContent> buildFiles
    ) throws IOException {
        return buildWithDiagnostics(buildFiles, null);
    }

    public DependencyDiscoveryResult buildWithDiagnostics(
            List<BuildFileContent> buildFiles,
            MavenBuildContext context
    ) throws IOException {
        return buildWithDiagnostics(buildFiles, context, null);
    }

    public DependencyDiscoveryResult buildWithDiagnostics(
            List<BuildFileContent> buildFiles,
            MavenBuildContext context,
            Path localRepositoryPath
    ) throws IOException {

        Path temporaryRepository =
                Files.createTempDirectory("upgradeguard-repository-");

        try {
            List<BuildFileContent> mavenPoms =
                    stageMavenPoms(buildFiles, temporaryRepository);

            List<DependencyDeclaration> allDependencies =
                    new ArrayList<>();
            List<DiscoveryDiagnostic> allDiagnostics =
                    new ArrayList<>();
            List<ManagedDependency> allManagedDependencies =
                    new ArrayList<>();
            List<ImportedBom> allImportedBoms =
                    new ArrayList<>();

            try (ModelResolverHandle resolverHandle =
                         openModelResolver(localRepositoryPath)) {

                for (BuildFileContent buildFile : mavenPoms) {

                    Path pomFile = temporaryRepository.resolve(
                            Path.of(buildFile.filePath()).normalize()
                    );

                    try {
                        DependencyDiscoveryResult pomResult =
                                buildPomWithDiagnostics(
                                        pomFile.toFile(),
                                        buildFile.content(),
                                        buildFile.filePath(),
                                        resolverHandle.resolver(),
                                        context
                                );

                        allDependencies.addAll(pomResult.dependencies());
                        allDiagnostics.addAll(pomResult.diagnostics());
                        allManagedDependencies.addAll(
                                pomResult.managedDependencies()
                        );
                        allImportedBoms.addAll(pomResult.importedBoms());
                    } catch (IOException e) {

                        allDiagnostics.add(
                                new DiscoveryDiagnostic(
                                        buildFile.filePath(),
                                        "ERROR",
                                        e.getMessage()
                                )
                        );
                    }
                }
            }

            return new DependencyDiscoveryResult(
                    List.copyOf(allDependencies),
                    List.copyOf(allDiagnostics),
                    List.copyOf(allManagedDependencies),
                    List.copyOf(allImportedBoms)
            );

        } finally {
            deleteDirectory(temporaryRepository);
        }
    }

    public List<EffectiveModelBundle> buildEffectiveModels(
            List<BuildFileContent> buildFiles,
            MavenBuildContext context
    ) throws IOException {
        return buildEffectiveModels(buildFiles, context, null);
    }

    public List<EffectiveModelBundle> buildEffectiveModels(
            List<BuildFileContent> buildFiles,
            MavenBuildContext context,
            Path localRepositoryPath
    ) throws IOException {

        Path temporaryRepository =
                Files.createTempDirectory("upgradeguard-repository-");

        try {
            List<BuildFileContent> mavenPoms =
                    stageMavenPoms(buildFiles, temporaryRepository);

            List<EffectiveModelBundle> bundles = new ArrayList<>();

            try (ModelResolverHandle resolverHandle =
                         openModelResolver(localRepositoryPath)) {

                for (BuildFileContent buildFile : mavenPoms) {
                    Path pomFile = temporaryRepository.resolve(
                            Path.of(buildFile.filePath()).normalize()
                    );

                    List<DiscoveryDiagnostic> diagnostics = new ArrayList<>();
                    DefaultModelBuildingRequest request =
                            createModelBuildingRequest(
                                    pomFile.toFile(),
                                    buildFile.content(),
                                    buildFile.filePath(),
                                    resolverHandle.resolver(),
                                    context,
                                    diagnostics
                            );

                    try {
                        ModelBuildingResult result =
                                new DefaultModelBuilderFactory()
                                        .newInstance()
                                        .build(request);

                        Model effective = result.getEffectiveModel();
                        Model raw = result.getRawModel();
                        bundles.add(new EffectiveModelBundle(
                                buildFile.filePath(),
                                effective != null ? effective : raw,
                                raw != null ? raw : effective,
                                diagnostics
                        ));
                    } catch (ModelBuildingException e) {
                        ModelBuildingResult partial = e.getResult();
                        if (partial == null
                                || (partial.getEffectiveModel() == null
                                && partial.getRawModel() == null)) {
                            diagnostics.add(new DiscoveryDiagnostic(
                                    buildFile.filePath(),
                                    "ERROR",
                                    "Unable to build Maven POM: " + e.getMessage()
                            ));
                            bundles.add(new EffectiveModelBundle(
                                    buildFile.filePath(),
                                    null,
                                    null,
                                    diagnostics
                            ));
                        } else {
                            Model effective = partial.getEffectiveModel() != null
                                    ? partial.getEffectiveModel()
                                    : partial.getRawModel();
                            Model raw = partial.getRawModel() != null
                                    ? partial.getRawModel()
                                    : effective;
                            diagnostics.add(new DiscoveryDiagnostic(
                                    buildFile.filePath(),
                                    "WARNING",
                                    "Maven could not build a complete effective model. "
                                            + e.getMessage()
                            ));
                            bundles.add(new EffectiveModelBundle(
                                    buildFile.filePath(),
                                    effective,
                                    raw,
                                    diagnostics
                            ));
                        }
                    }
                }
            }

            return List.copyOf(bundles);
        } finally {
            deleteDirectory(temporaryRepository);
        }
    }

    private List<BuildFileContent> stageMavenPoms(
            List<BuildFileContent> buildFiles,
            Path temporaryRepository
    ) throws IOException {

        List<BuildFileContent> mavenFiles = buildFiles.stream()
                .filter(file -> file.buildTool() == BuildTool.MAVEN)
                .toList();

        List<BuildFileContent> stagedPoms = new ArrayList<>();
        Set<Path> writtenPaths = new HashSet<>();

        // Reconstruct the repository's Maven POM directory structure.
        for (BuildFileContent buildFile : mavenFiles) {

            Path relativePath =
                    Path.of(buildFile.filePath()).normalize();

            if (relativePath.isAbsolute()
                    || relativePath.startsWith("..")) {
                throw new IOException(
                        "Invalid repository file path: "
                                + buildFile.filePath()
                );
            }

            if (!relativePath.getFileName().toString().equals("pom.xml")) {
                continue;
            }

            if (!writtenPaths.add(relativePath)) {
                throw new IOException(
                        "Duplicate Maven POM path: " + relativePath
                );
            }

            Path destination = temporaryRepository.resolve(relativePath)
                    .normalize();

            if (!destination.startsWith(temporaryRepository)) {
                throw new IOException("Invalid Maven POM destination");
            }

            Files.createDirectories(destination.getParent());
            Files.writeString(destination, buildFile.content());
            stagedPoms.add(buildFile);
        }

        return stagedPoms;
    }

    private DefaultModelBuildingRequest createModelBuildingRequest(
            File pomFile,
            String xmlContent,
            String sourceFile,
            ModelResolver resolver,
            MavenBuildContext context,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        DefaultModelBuildingRequest request =
                new DefaultModelBuildingRequest();

        request.setPomFile(pomFile);
        request.setValidationLevel(
                ModelBuildingRequest.VALIDATION_LEVEL_MINIMAL
        );
        request.setLocationTracking(true);
        request.setModelResolver(resolver);

        if (context == null) {
            request.setSystemProperties(new Properties());
            request.setUserProperties(new Properties());
            return request;
        }

        request.setSystemProperties(buildContextSystemProperties(context));
        request.setUserProperties(buildContextUserProperties(context));
        applyProfileActivation(
                request,
                pomFile,
                xmlContent,
                sourceFile,
                context,
                diagnostics
        );
        return request;
    }

    private Properties buildContextSystemProperties(MavenBuildContext context) {
        Properties properties = new Properties();

        for (Map.Entry<String, String> entry :
                context.systemProperties().entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                properties.setProperty(entry.getKey(), entry.getValue());
            }
        }

        if (context.jdkVersion() != null && !context.jdkVersion().isBlank()) {
            properties.setProperty("java.version", context.jdkVersion());
        }

        if (context.osName() != null && !context.osName().isBlank()) {
            properties.setProperty("os.name", context.osName());
        } else if (context.osFamily() != null
                && !context.osFamily().isBlank()
                && !properties.containsKey("os.name")) {
            String synthesizedOsName = osNameForFamily(context.osFamily());
            if (synthesizedOsName != null) {
                properties.setProperty("os.name", synthesizedOsName);
            }
        }

        if (context.osArch() != null && !context.osArch().isBlank()) {
            properties.setProperty("os.arch", context.osArch());
        }
        if (context.osVersion() != null && !context.osVersion().isBlank()) {
            properties.setProperty("os.version", context.osVersion());
        }

        return properties;
    }

    private Properties buildContextUserProperties(MavenBuildContext context) {
        Properties properties = new Properties();
        for (Map.Entry<String, String> entry :
                context.userProperties().entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                properties.setProperty(entry.getKey(), entry.getValue());
            }
        }
        return properties;
    }

    private String osNameForFamily(String osFamily) {
        return switch (osFamily.toLowerCase(Locale.ROOT)) {
            case "unix" -> "Linux";
            case "windows" -> "Windows";
            case "mac" -> "Mac OS X";
            default -> null;
        };
    }

    private void applyProfileActivation(
            DefaultModelBuildingRequest request,
            File pomFile,
            String xmlContent,
            String sourceFile,
            MavenBuildContext context,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        Set<String> activeProfileIds =
                new LinkedHashSet<>(context.explicitlyActiveProfiles());
        Set<String> inactiveProfileIds =
                new LinkedHashSet<>(context.explicitlyInactiveProfiles());

        if (xmlContent != null) {
            try {
                List<MavenProfileDefinition> pomProfiles =
                        profileDiscovery.discover(xmlContent, sourceFile);

                if (!pomProfiles.isEmpty()) {
                    MavenBuildContext effectiveContext =
                            context.projectDirectory() != null
                                    ? context
                                    : new MavenBuildContext(
                                            context.jdkVersion(),
                                            context.osName(),
                                            context.osFamily(),
                                            context.osArch(),
                                            context.osVersion(),
                                            context.systemProperties(),
                                            context.userProperties(),
                                            pomFile.toPath().toAbsolutePath().getParent(),
                                            context.explicitlyActiveProfiles(),
                                            context.explicitlyInactiveProfiles()
                                    );

                    Set<MavenProfileDefinition> evaluatedActive =
                            profileActivationEvaluator.evaluate(
                                    pomProfiles,
                                    effectiveContext
                            );

                    Set<String> evaluatedActiveIds = new HashSet<>();
                    for (MavenProfileDefinition profile : evaluatedActive) {
                        evaluatedActiveIds.add(profile.profileId());
                        activeProfileIds.add(profile.profileId());
                    }

                    // Explicitly deactivate non-matching profiles so host JVM
                    // properties do not leak into DefaultModelBuilder.
                    for (MavenProfileDefinition profile : pomProfiles) {
                        if (!evaluatedActiveIds.contains(profile.profileId())
                                && !activeProfileIds.contains(profile.profileId())) {
                            inactiveProfileIds.add(profile.profileId());
                        }
                    }
                }
            } catch (IOException | IllegalArgumentException e) {
                diagnostics.add(
                        new DiscoveryDiagnostic(
                                sourceFile,
                                "WARNING",
                                "Incomplete profile activation evaluation: "
                                        + e.getMessage()
                        )
                );
            }
        }

        if (!activeProfileIds.isEmpty()) {
            request.setActiveProfileIds(List.copyOf(activeProfileIds));
        }
        if (!inactiveProfileIds.isEmpty()) {
            request.setInactiveProfileIds(List.copyOf(inactiveProfileIds));
        }
    }

    private DependencyDiscoveryResult buildPomWithDiagnostics(
            File pomFile,
            String xmlContent,
            String sourceFile,
            ModelResolver resolver,
            MavenBuildContext context
    ) throws IOException {

        List<DiscoveryDiagnostic> diagnostics = new ArrayList<>();

        DefaultModelBuildingRequest request = createModelBuildingRequest(
                pomFile,
                xmlContent,
                sourceFile,
                resolver,
                context,
                diagnostics
        );

        try {
            ModelBuildingResult result =
                    new DefaultModelBuilderFactory()
                            .newInstance()
                            .build(request);

            return toDiscoveryResult(result, sourceFile, diagnostics);

        } catch (ModelBuildingException e) {

            ModelBuildingResult partialResult = e.getResult();

            if (partialResult == null) {
                throw new IOException(
                        "Unable to build Maven POM: " + sourceFile,
                        e
                );
            }

            if (partialResult.getEffectiveModel() == null
                    && partialResult.getRawModel() == null) {
                throw new IOException(
                        "Unable to extract dependencies from Maven POM: "
                                + sourceFile,
                        e
                );
            }

            diagnostics.add(
                    new DiscoveryDiagnostic(
                            sourceFile,
                            "WARNING",
                            "Maven could not build a complete effective model. "
                                    + "Dependencies were extracted from a partial model. "
                                    + e.getMessage()
                    )
            );

            return toDiscoveryResult(partialResult, sourceFile, diagnostics);
        }
    }

    private DependencyDiscoveryResult toDiscoveryResult(
            ModelBuildingResult result,
            String sourceFile,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        Model effectiveModel = result.getEffectiveModel();
        Model rawModel = result.getRawModel();

        if (effectiveModel == null) {
            effectiveModel = rawModel;
        }
        if (rawModel == null) {
            rawModel = effectiveModel;
        }

        List<DependencyDeclaration> dependencies =
                convertDependencies(effectiveModel, rawModel, sourceFile);
        List<ManagedDependency> managedDependencies =
                convertManagedDependencies(
                        result,
                        effectiveModel,
                        rawModel,
                        sourceFile
                );
        List<ImportedBom> importedBoms =
                convertImportedBoms(rawModel, sourceFile);

        return new DependencyDiscoveryResult(
                dependencies,
                List.copyOf(diagnostics),
                managedDependencies,
                importedBoms
        );
    }

    private List<DependencyDeclaration> convertDependencies(
            Model effectiveModel,
            Model rawModel,
            String sourceFile
    ) {
        List<DependencyDeclaration> dependencies = new ArrayList<>();

        for (Dependency dependency : effectiveModel.getDependencies()) {

            boolean declaredInCurrentPom =
                    rawModel.getDependencies().stream()
                            .anyMatch(rawDependency ->
                                    sameDependency(rawDependency, dependency)
                            );

            dependencies.add(
                    new DependencyDeclaration(
                            dependency.getGroupId(),
                            dependency.getArtifactId(),
                            dependency.getVersion(),
                            dependency.getScope() == null
                                    ? "compile"
                                    : dependency.getScope(),
                            dependency.isOptional(),
                            sourceFile,
                            declaredInCurrentPom
                                    ? "DIRECT"
                                    : "INHERITED"
                    )
            );
        }

        return dependencies;
    }

    private List<ManagedDependency> convertManagedDependencies(
            ModelBuildingResult result,
            Model effectiveModel,
            Model rawModel,
            String sourceFile
    ) {
        List<ManagedDependency> managedDependencies = new ArrayList<>();

        if (effectiveModel.getDependencyManagement() == null) {
            return managedDependencies;
        }

        List<Dependency> rawManagedDependencies =
                rawModel.getDependencyManagement() == null
                        ? List.of()
                        : rawModel.getDependencyManagement().getDependencies();

        List<String> modelIds = result.getModelIds() == null
                ? List.of()
                : result.getModelIds();
        String currentModelId = modelIds.isEmpty() ? null : modelIds.get(0);
        Set<String> parentModelIds = modelIds.size() > 1
                ? new HashSet<>(modelIds.subList(1, modelIds.size()))
                : Set.of();

        Set<String> importedBomIds =
                collectImportedBomIds(result, modelIds, effectiveModel);

        for (Dependency dependency :
                effectiveModel.getDependencyManagement().getDependencies()) {

            boolean declaredInCurrentPom =
                    rawManagedDependencies.stream()
                            .anyMatch(rawDependency ->
                                    sameDependency(rawDependency, dependency)
                            );

            String managementSource = resolveManagementSource(
                    dependency,
                    declaredInCurrentPom,
                    currentModelId,
                    parentModelIds,
                    importedBomIds
            );

            managedDependencies.add(
                    new ManagedDependency(
                            dependency.getGroupId(),
                            dependency.getArtifactId(),
                            dependency.getVersion(),
                            dependency.getScope(),
                            dependency.isOptional(),
                            sourceFile,
                            declaredInCurrentPom
                                    ? "DIRECT"
                                    : "INHERITED",
                            managementSource
                    )
            );
        }

        return managedDependencies;
    }

    private Set<String> collectImportedBomIds(
            ModelBuildingResult result,
            List<String> modelIds,
            Model effectiveModel
    ) {
        Set<String> bomIds = new HashSet<>();
        Properties effectiveProps =
                effectiveModel != null && effectiveModel.getProperties() != null
                        ? effectiveModel.getProperties()
                        : new Properties();

        for (String modelId : modelIds) {
            Model model = result.getRawModel(modelId);
            if (model == null) {
                continue;
            }
            if (model.getDependencyManagement() != null) {
                addBomIdsFromDependencies(
                        model.getDependencyManagement().getDependencies(),
                        effectiveProps,
                        bomIds
                );
            }
            List<Profile> activeProfiles = result.getActivePomProfiles(modelId);
            if (activeProfiles != null && !activeProfiles.isEmpty()) {
                for (Profile profile : activeProfiles) {
                    if (profile.getDependencyManagement() != null) {
                        addBomIdsFromDependencies(
                                profile.getDependencyManagement().getDependencies(),
                                effectiveProps,
                                bomIds
                        );
                    }
                }
            }
        }
        return bomIds;
    }

    private void addBomIdsFromDependencies(
            List<Dependency> dependencies,
            Properties effectiveProps,
            Set<String> bomIds
    ) {
        for (Dependency dep : dependencies) {
            if ("pom".equals(dep.getType())
                    && "import".equals(dep.getScope())
                    && dep.getGroupId() != null
                    && dep.getArtifactId() != null
                    && dep.getVersion() != null) {
                String groupId = interpolateProperty(dep.getGroupId(), effectiveProps);
                String artifactId = interpolateProperty(dep.getArtifactId(), effectiveProps);
                String version = interpolateProperty(dep.getVersion(), effectiveProps);
                bomIds.add(groupId + ":" + artifactId + ":" + version);
            }
        }
    }

    private String interpolateProperty(String value, Properties props) {
        if (value == null || !value.contains("${")) {
            return value;
        }
        String resolved = value;
        for (String name : props.stringPropertyNames()) {
            resolved = resolved.replace("${" + name + "}", props.getProperty(name));
        }
        return resolved;
    }

    private String resolveManagementSource(
            Dependency dependency,
            boolean declaredInCurrentPom,
            String currentModelId,
            Set<String> parentModelIds,
            Set<String> importedBomIds
    ) {
        InputLocation location = dependency.getLocation("");
        InputSource source = location == null ? null : location.getSource();
        String sourceModelId = source == null ? null : source.getModelId();

        if (sourceModelId != null) {
            if (sourceModelId.equals(currentModelId)) {
                return "LOCAL";
            }
            if (importedBomIds.contains(sourceModelId)) {
                return "IMPORTED_BOM";
            }
            if (parentModelIds.contains(sourceModelId)) {
                return "PARENT_POM";
            }
            // Source model ID is neither current POM, parent chain, nor a directly
            // known imported BOM (e.g., transitive BOM-of-BOM). Do not fabricate provenance.
            return "UNKNOWN";
        }

        if (declaredInCurrentPom) {
            return "LOCAL";
        }

        return "UNKNOWN";
    }

    private ModelResolverHandle openModelResolver(Path localRepositoryPath) {
        if (localRepositoryPath != null) {
            LocalRepositoryModelResolver local =
                    new LocalRepositoryModelResolver(localRepositoryPath);
            return new ModelResolverHandle(local, local);
        }
        MavenCentralModelResolver central = new MavenCentralModelResolver();
        return new ModelResolverHandle(central, central);
    }

    private record ModelResolverHandle(
            ModelResolver resolver,
            AutoCloseable closeable
    ) implements AutoCloseable {
        @Override
        public void close() {
            try {
                closeable.close();
            } catch (Exception ignored) {
                // Best-effort cleanup of resolver resources.
            }
        }
    }

    private List<ImportedBom> convertImportedBoms(
            Model rawModel,
            String sourceFile
    ) {
        List<ImportedBom> importedBoms = new ArrayList<>();

        if (rawModel.getDependencyManagement() == null) {
            return importedBoms;
        }

        for (Dependency dependency :
                rawModel.getDependencyManagement().getDependencies()) {

            if ("pom".equals(dependency.getType())
                    && "import".equals(dependency.getScope())) {

                importedBoms.add(
                        new ImportedBom(
                                sourceFile,
                                dependency.getGroupId(),
                                dependency.getArtifactId(),
                                dependency.getVersion()
                        )
                );
            }
        }

        return importedBoms;
    }

    private boolean sameDependency(
            Dependency first,
            Dependency second
    ) {
        return Objects.equals(
                first.getGroupId(),
                second.getGroupId()
        )
                && Objects.equals(
                first.getArtifactId(),
                second.getArtifactId()
        )
                && Objects.equals(
                first.getType(),
                second.getType()
        )
                && Objects.equals(
                first.getClassifier(),
                second.getClassifier()
        );
    }

    private void deleteDirectory(Path directory) throws IOException {

        if (!Files.exists(directory)) {
            return;
        }

        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(
                    Comparator.reverseOrder()
            ).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
