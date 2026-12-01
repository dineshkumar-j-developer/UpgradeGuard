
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
import java.util.HashSet;
import java.util.List;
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

                Path relativePath = Path.of(buildFile.filePath()).normalize();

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
                            buildPom(pomFile.toFile(),
                                    buildFile.filePath(),
                                    resolver);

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
                    sourceFile
            );

        } catch (ModelBuildingException e) {

            ModelBuildingResult partialResult = e.getResult();

            if (partialResult == null) {
                throw new IOException(
                        "Unable to build effective Maven POM: " + sourceFile,
                        e
                );
            }

            Model partialModel = partialResult.getEffectiveModel();

            if (partialModel == null) {
                partialModel = partialResult.getRawModel();
            }

            if (partialModel == null) {
                throw new IOException(
                        "Unable to extract dependencies from Maven POM: "
                                + sourceFile,
                        e
                );
            }

            return convertDependencies(partialModel, sourceFile);
        }
    }

    private List<DependencyDeclaration> convertDependencies(
            Model model,
            String sourceFile
    ) {

        List<DependencyDeclaration> dependencies =
                new ArrayList<>();

        for (Dependency dependency : model.getDependencies()) {

            dependencies.add(
                    new DependencyDeclaration(
                            dependency.getGroupId(),
                            dependency.getArtifactId(),
                            dependency.getVersion(),
                            dependency.getScope() == null
                                    ? "compile"
                                    : dependency.getScope(),
                            dependency.isOptional(),
                            sourceFile
                    )
            );
        }

        return dependencies;
    }


    private void deleteDirectory(Path directory) throws IOException {

        if (!Files.exists(directory)) {
            return;
        }

        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(
                    java.util.Comparator.reverseOrder()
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
                    List.copyOf(allDiagnostics)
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

            List<DependencyDeclaration> dependencies =
                    convertDependencies(
                            result.getEffectiveModel(),
                            sourceFile
                    );

            return new DependencyDiscoveryResult(
                    dependencies,
                    List.of()
            );

        } catch (ModelBuildingException e) {

            ModelBuildingResult partialResult = e.getResult();

            if (partialResult == null) {
                throw new IOException(
                        "Unable to build Maven POM: " + sourceFile,
                        e
                );
            }

            Model partialModel = partialResult.getEffectiveModel();

            if (partialModel == null) {
                partialModel = partialResult.getRawModel();
            }

            if (partialModel == null) {
                throw new IOException(
                        "Unable to extract dependencies from Maven POM: "
                                + sourceFile,
                        e
                );
            }

            List<DependencyDeclaration> dependencies =
                    convertDependencies(partialModel, sourceFile);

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
                    List.of(diagnostic)
            );
        }
    }
}
