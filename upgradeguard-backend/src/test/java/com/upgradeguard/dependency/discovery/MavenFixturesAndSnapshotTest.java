package com.upgradeguard.dependency.discovery;

import com.upgradeguard.dependency.graph.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MavenFixturesAndSnapshotTest {

    private final MavenEffectiveModelBuilder modelBuilder = new MavenEffectiveModelBuilder();
    private final MavenDependencyGraphResolver graphResolver = new MavenDependencyGraphResolver();

    @TempDir
    Path localRepo;

    private MavenBuildContext baselineContext() {
        return new MavenBuildContext("21", "Linux", "unix", "amd64", null, Map.of(), Map.of(), null, Set.of(), Set.of());
    }

    @Test
    void shouldHandleSingleModuleAndPropertyInterpolation() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.fixture</groupId>
                    <artifactId>single-app</artifactId>
                    <version>1.0.0</version>
                    <properties>
                        <lib.version>2.3.4</lib.version>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>com.fixture</groupId>
                            <artifactId>core-lib</artifactId>
                            <version>${lib.version}</version>
                        </dependency>
                    </dependencies>
                </project>
                """;
        List<DependencyDeclaration> deps = modelBuilder.build(pom, "pom.xml");
        assertEquals(1, deps.size());
        assertEquals("2.3.4", deps.get(0).version());
    }

    @Test
    void shouldHandleMultiModuleParentChildAndDependencyManagement() throws Exception {
        String parentPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.fixture</groupId>
                    <artifactId>parent-app</artifactId>
                    <version>1.0.0</version>
                    <packaging>pom</packaging>
                    <modules>
                        <module>child-a</module>
                    </modules>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.fixture</groupId>
                                <artifactId>managed-lib</artifactId>
                                <version>3.1.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """;
        String childPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.fixture</groupId>
                        <artifactId>parent-app</artifactId>
                        <version>1.0.0</version>
                        <relativePath>../pom.xml</relativePath>
                    </parent>
                    <artifactId>child-a</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>com.fixture</groupId>
                            <artifactId>managed-lib</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """;

        var files = List.of(
                new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, parentPom),
                new BuildFileContent("child-a/pom.xml", "child-a/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, childPom)
        );
        var bundles = modelBuilder.buildEffectiveModels(files, baselineContext(), localRepo);
        var childBundle = bundles.stream().filter(b -> b.sourceFile().equals("child-a/pom.xml")).findFirst().orElseThrow();
        assertNotNull(childBundle.effectiveModel());
        assertEquals("3.1.0", childBundle.effectiveModel().getDependencies().get(0).getVersion());
    }

    @Test
    void shouldResolveTransitiveDependenciesExclusionsAndVersionConflicts() throws Exception {
        installArtifact("com.fixture", "leaf", "1.0.0", "");
        installArtifact("com.fixture", "leaf", "2.0.0", "");
        installArtifact("com.fixture", "excluded-lib", "1.0.0", "");
        installArtifact("com.fixture", "mid-a", "1.0.0", """
                <dependencies>
                    <dependency><groupId>com.fixture</groupId><artifactId>leaf</artifactId><version>1.0.0</version></dependency>
                    <dependency><groupId>com.fixture</groupId><artifactId>excluded-lib</artifactId><version>1.0.0</version></dependency>
                </dependencies>
                """);
        installArtifact("com.fixture", "mid-b", "1.0.0", """
                <dependencies>
                    <dependency><groupId>com.fixture</groupId><artifactId>leaf</artifactId><version>2.0.0</version></dependency>
                </dependencies>
                """);

        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.fixture</groupId>
                    <artifactId>conflict-app</artifactId>
                    <version>1.0.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.fixture</groupId>
                            <artifactId>mid-a</artifactId>
                            <version>1.0.0</version>
                            <exclusions>
                                <exclusion><groupId>com.fixture</groupId><artifactId>excluded-lib</artifactId></exclusion>
                            </exclusions>
                        </dependency>
                        <dependency>
                            <groupId>com.fixture</groupId>
                            <artifactId>mid-b</artifactId>
                            <version>1.0.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        var files = List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, appPom));
        var ctx = baselineContext();
        var bundle = modelBuilder.buildEffectiveModels(files, ctx, localRepo).get(0);
        ModuleDependencyGraph graph = graphResolver.resolveModule(bundle, ctx, MavenResolverConfiguration.offline(localRepo));

        assertTrue(graph.complete());
        assertTrue(graph.nodes().stream().anyMatch(n -> "leaf".equals(n.coordinate().artifactId())));
        assertFalse(graph.nodes().stream().anyMatch(n -> "excluded-lib".equals(n.coordinate().artifactId())));
        assertFalse(graph.versionConflicts().isEmpty());
    }

    @Test
    void shouldReportDiagnosticsForMissingParentInvalidPomAndUnresolvedDependency() throws Exception {
        String missingParent = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.missing</groupId>
                        <artifactId>nope</artifactId>
                        <version>9.9.9</version>
                    </parent>
                    <artifactId>orphan</artifactId>
                </project>
                """;
        var missingResult = modelBuilder.buildEffectiveModels(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, missingParent)),
                baselineContext(),
                localRepo
        );
        assertFalse(missingResult.get(0).diagnostics().isEmpty());

        String invalidPom = "<project><broken></project>";
        var invalidResult = modelBuilder.buildEffectiveModels(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, invalidPom)),
                baselineContext(),
                localRepo
        );
        assertFalse(invalidResult.get(0).diagnostics().isEmpty());

        String unresolvedPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.fixture</groupId>
                    <artifactId>unresolved-app</artifactId>
                    <version>1.0.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.missing</groupId>
                            <artifactId>ghost-lib</artifactId>
                            <version>1.2.3</version>
                        </dependency>
                    </dependencies>
                </project>
                """;
        var ctx = baselineContext();
        var bundle = modelBuilder.buildEffectiveModels(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, unresolvedPom)),
                ctx,
                localRepo
        ).get(0);
        ModuleDependencyGraph graph = graphResolver.resolveModule(bundle, ctx, MavenResolverConfiguration.offline(localRepo));
        assertFalse(graph.complete());
        assertFalse(graph.unresolvedArtifacts().isEmpty());
    }

    private void installArtifact(String groupId, String artifactId, String version, String bodyXml) throws Exception {
        Path dir = localRepo.resolve(groupId.replace('.', '/')).resolve(artifactId).resolve(version);
        Files.createDirectories(dir);
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>%s</groupId>
                    <artifactId>%s</artifactId>
                    <version>%s</version>
                    %s
                </project>
                """.formatted(groupId, artifactId, version, bodyXml);
        Files.writeString(dir.resolve(artifactId + "-" + version + ".pom"), pom);
        Files.write(dir.resolve(artifactId + "-" + version + ".jar"), new byte[0]);
    }
}
