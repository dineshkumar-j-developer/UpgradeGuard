
package com.upgradeguard.dependency.discovery;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.building.DefaultModelBuilderFactory;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingException;
import org.apache.maven.model.building.ModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingResult;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

@Component
public class MavenEffectiveModelBuilder {

    public List<DependencyDeclaration> build(
            List<BuildFileContent> buildFiles
    ) throws IOException {

        Path temporaryRepository =
                Files.createTempDirectory("upgradeguard-repository-");

        try {
            List<BuildFileContent> mavenFiles = buildFiles.stream()
                    .filter(file -> file.buildTool() == BuildTool.MAVEN)
                    .toList();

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
            }

            List<DependencyDeclaration> allDependencies =
                    new ArrayList<>();

            try (MavenCentralModelResolver resolver =
                         new MavenCentralModelResolver()) {

                for (BuildFileContent buildFile : mavenFiles) {

                    Path relativePath =
                            Path.of(buildFile.filePath()).normalize();

                    if (!relativePath.getFileName().toString().equals("pom.xml")) {
                        continue;
                    }

                    Path pomFile = temporaryRepository.resolve(relativePath);

                    List<DependencyDeclaration> dependencies =
                            buildPom(
                                    pomFile.toFile(),
                                    buildFile.filePath(),
                                    resolver
                            );

                    allDependencies.addAll(dependencies);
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

        File temporaryPom = File.createTempFile(
                "upgradeguard-",
                ".pom"
        );

        try {
            Files.writeString(temporaryPom.toPath(), xmlContent);

            try (MavenCentralModelResolver resolver =
                         new MavenCentralModelResolver()) {

                return buildPom(
                        temporaryPom,
                        sourceFile,
                        resolver
                );
            }

        } finally {
            Files.deleteIfExists(temporaryPom.toPath());
        }
    }

    private List<DependencyDeclaration> buildPom(
            File pomFile,
            String sourceFile,
            MavenCentralModelResolver resolver
    ) throws IOException {

        DefaultModelBuildingRequest request =
                new DefaultModelBuildingRequest();

        request.setPomFile(pomFile);

        request.setValidationLevel(
                ModelBuildingRequest.VALIDATION_LEVEL_MINIMAL
        );

        request.setSystemProperties(System.getProperties());
        request.setModelResolver(resolver);

        try {
            ModelBuildingResult result =
                    new DefaultModelBuilderFactory()
                            .newInstance()
                            .build(request);

            return convertDependencies(
                    result.getEffectiveModel(),
                    result.getRawModel(),
                    sourceFile
            );

        } catch (ModelBuildingException e) {

            ModelBuildingResult partialResult = e.getResult();


            if (partialResult == null) {
                throw new IOException(
                        "Unable to build Maven POM: " + sourceFile,
                        e
                );
            }

            Model effectiveModel = partialResult.getEffectiveModel();
            Model rawModel = partialResult.getRawModel();

            if (effectiveModel == null) {
                effectiveModel = rawModel;
            }

            if (rawModel == null) {
                rawModel = effectiveModel;
            }

            if (effectiveModel == null) {
                throw new IOException(
                        "Unable to extract dependencies from Maven POM: "
                                + sourceFile,
                        e
                );
            }

            return convertDependencies(
                    effectiveModel,
                    rawModel,
                    sourceFile
            );
        }
    }

    private List<DependencyDeclaration> convertDependencies(
            Model effectiveModel,
            Model rawModel,
            String sourceFile
    ) {

        List<DependencyDeclaration> dependencies =
                new ArrayList<>();

        for (Dependency dependency : effectiveModel.getDependencies()) {

            boolean declaredInCurrentPom =
                    rawModel.getDependencies().stream()
                            .anyMatch(rawDependency ->
                                    sameDependency(
                                            rawDependency,
                                            dependency
                                    )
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
            String sourceFile
    ) {
        Model effectiveModel = result.getEffectiveModel();
        Model rawModel = result.getRawModel();

        List<ManagedDependency> managedDependencies =
                new ArrayList<>();

        if (effectiveModel.getDependencyManagement() == null) {
            return managedDependencies;
        }

        List<Dependency> rawManagedDependencies =
                rawModel.getDependencyManagement() == null
                        ? List.of()
                        : rawModel.getDependencyManagement().getDependencies();

        for (Dependency dependency :
                effectiveModel.getDependencyManagement().getDependencies()) {

            boolean declaredInCurrentPom =
                    rawManagedDependencies.stream()
                            .anyMatch(rawDependency ->
                                    sameDependency(rawDependency, dependency)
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
                            "UNKNOWN"
                    )
            );
        }

        return managedDependencies;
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

    public DependencyDiscoveryResult buildWithDiagnostics(
            List<BuildFileContent> buildFiles
    ) throws IOException {

        Path temporaryRepository =
                Files.createTempDirectory("upgradeguard-repository-");

        try {
            List<BuildFileContent> mavenFiles = buildFiles.stream()
                    .filter(file -> file.buildTool() == BuildTool.MAVEN)
                    .toList();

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

                Path destination = temporaryRepository
                        .resolve(relativePath)
                        .normalize();

                if (!destination.startsWith(temporaryRepository)) {
                    throw new IOException("Invalid Maven POM destination");
                }

                Files.createDirectories(destination.getParent());
                Files.writeString(destination, buildFile.content());
            }

            List<DependencyDeclaration> allDependencies =
                    new ArrayList<>();

            List<DiscoveryDiagnostic> allDiagnostics =
                    new ArrayList<>();
            List<ManagedDependency> allManagedDependencies =
                    new ArrayList<>();
            List<ImportedBom> allImportedBoms =
                    new ArrayList<>();
            try (MavenCentralModelResolver resolver =
                         new MavenCentralModelResolver()) {

                for (BuildFileContent buildFile : mavenFiles) {

                    Path relativePath =
                            Path.of(buildFile.filePath()).normalize();

                    if (!relativePath.getFileName().toString().equals("pom.xml")) {
                        continue;
                    }

                    Path pomFile =
                            temporaryRepository.resolve(relativePath);

                    try {
                        DependencyDiscoveryResult pomResult =
                                buildPomWithDiagnostics(
                                        pomFile.toFile(),
                                        buildFile.filePath(),
                                        resolver
                                );

                        allDependencies.addAll(pomResult.dependencies());
                        allDiagnostics.addAll(pomResult.diagnostics());
                        allManagedDependencies.addAll(pomResult.managedDependencies());
                        allImportedBoms.addAll(
                                pomResult.importedBoms()
                        );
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

    private DependencyDiscoveryResult buildPomWithDiagnostics(
            File pomFile,
            String sourceFile,
            MavenCentralModelResolver resolver
    ) throws IOException {

        DefaultModelBuildingRequest request =
                new DefaultModelBuildingRequest();

        request.setPomFile(pomFile);

        request.setValidationLevel(
                ModelBuildingRequest.VALIDATION_LEVEL_MINIMAL
        );

        request.setSystemProperties(System.getProperties());
        request.setModelResolver(resolver);

        try {
            ModelBuildingResult result =
                    new DefaultModelBuilderFactory()
                            .newInstance()
                            .build(request);


            if (result.getEffectiveModel().getDependencyManagement() != null) {
                for (Dependency dependency :
                        result.getEffectiveModel()
                                .getDependencyManagement()
                                .getDependencies()) {


                }
            }

            List<DependencyDeclaration> dependencies =
                    convertDependencies(
                            result.getEffectiveModel(),
                            result.getRawModel(),
                            sourceFile
                    );
            List<ManagedDependency> managedDependencies =
                    convertManagedDependencies(
                            result,
                            sourceFile
                    );
            List<ImportedBom> importedBoms =
                    convertImportedBoms(
                            result.getRawModel(),
                            sourceFile
                    );

            return new DependencyDiscoveryResult(
                    dependencies,
                    List.of(),
                    managedDependencies,
                    importedBoms
            );

        } catch (ModelBuildingException e) {

            ModelBuildingResult partialResult = e.getResult();

            if (partialResult == null) {
                throw new IOException(
                        "Unable to build Maven POM: " + sourceFile,
                        e
                );
            }

            Model effectiveModel = partialResult.getEffectiveModel();
            Model rawModel = partialResult.getRawModel();

            if (effectiveModel == null) {
                effectiveModel = rawModel;
            }

            if (rawModel == null) {
                rawModel = effectiveModel;
            }

            if (effectiveModel == null) {
                throw new IOException(
                        "Unable to extract dependencies from Maven POM: "
                                + sourceFile,
                        e
                );
            }

            List<DependencyDeclaration> dependencies =
                    convertDependencies(
                            effectiveModel,
                            rawModel,
                            sourceFile
                    );
            List<ManagedDependency> managedDependencies =
                    convertManagedDependencies(
                            partialResult,
                            sourceFile
                    );

            List<ImportedBom> importedBoms =
                    convertImportedBoms(
                            rawModel,
                            sourceFile
                    );
            DiscoveryDiagnostic diagnostic =
                    new DiscoveryDiagnostic(
                            sourceFile,
                            "WARNING",
                            "Maven could not build a complete effective model. "
                                    + "Dependencies were extracted from a partial model. "
                                    + e.getMessage()
                    );

            return new DependencyDiscoveryResult(
                    dependencies,
                    List.of(diagnostic),
                    managedDependencies,
                    importedBoms
            );
        }
    }
}
