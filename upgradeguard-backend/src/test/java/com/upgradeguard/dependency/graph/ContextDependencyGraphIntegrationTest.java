package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyFileRole;
import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextDependencyGraphIntegrationTest {

    @TempDir
    Path localRepo;

    private ContextDependencyGraphService service;
    private MavenResolverConfiguration resolverConfig;

    @BeforeEach
    void setUp() {
        service = new ContextDependencyGraphService(
                new MavenProfileDiscovery(),
                new MavenBuildContextGenerator(),
                new MavenEffectiveModelBuilder(),
                new MavenDependencyGraphResolver()
        );
        resolverConfig = MavenResolverConfiguration.offline(localRepo);
    }

    @Test
    void shouldResolveTransitiveDependenciesAndMediateNearestVersion() throws Exception {
        // lib-a:1.0 -> lib-c:1.0 (depth 2)
        installPom("com.test", "lib-a", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>lib-a</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>lib-c</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        // lib-b:1.0 -> lib-d:1.0 -> lib-c:2.0 (depth 3)
        installPom("com.test", "lib-b", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>lib-b</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>lib-d</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        installPom("com.test", "lib-d", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>lib-d</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>lib-c</artifactId>
                            <version>2.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        installSimplePom("com.test", "lib-c", "1.0");
        installSimplePom("com.test", "lib-c", "2.0");

        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>lib-a</artifactId>
                            <version>1.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>lib-b</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        List<ContextDependencyGraph> graphs = service.resolveAllContextGraphs(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, appPom)),
                null,
                10,
                resolverConfig
        );

        assertEquals(1, graphs.size());
        ModuleDependencyGraph module = graphs.get(0).moduleGraphs().get(0);
        assertTrue(module.complete());
        assertTrue(module.nodes().stream()
                .anyMatch(n -> n.coordinate().artifactId().equals("lib-c")
                        && n.coordinate().version().equals("1.0")));
        assertFalse(module.nodes().stream()
                .anyMatch(n -> n.coordinate().artifactId().equals("lib-c")
                        && n.coordinate().version().equals("2.0")));
        assertTrue(module.versionConflicts().stream()
                .anyMatch(c -> c.versionlessKey().equals("com.test:lib-c:jar")
                        && "1.0".equals(c.selectedVersion())
                        && "2.0".equals(c.overriddenVersion())
                        && "NEAREST_DEFINITION".equals(c.reason())
                        && c.winningPath().size() >= 2
                        && c.overriddenPath().size() >= 3));
    }

    @Test
    void shouldApplyExclusionsAndDependencyManagement() throws Exception {
        installPom("com.test", "starter", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>starter</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>excluded-lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>managed-lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        installSimplePom("com.test", "excluded-lib", "1.0");
        installSimplePom("com.test", "managed-lib", "1.0");
        installSimplePom("com.test", "managed-lib", "3.0");

        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>app-dm</artifactId>
                    <version>1.0</version>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.test</groupId>
                                <artifactId>managed-lib</artifactId>
                                <version>3.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>starter</artifactId>
                            <version>1.0</version>
                            <exclusions>
                                <exclusion>
                                    <groupId>com.test</groupId>
                                    <artifactId>excluded-lib</artifactId>
                                </exclusion>
                            </exclusions>
                        </dependency>
                    </dependencies>
                </project>
                """;

        List<ContextDependencyGraph> graphs = service.resolveAllContextGraphs(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, appPom)),
                null,
                10,
                resolverConfig
        );

        ModuleDependencyGraph module = graphs.get(0).moduleGraphs().get(0);
        assertTrue(module.complete());
        assertFalse(module.nodes().stream()
                .anyMatch(n -> n.coordinate().artifactId().equals("excluded-lib")));
        assertTrue(module.edges().stream()
                .anyMatch(e -> e.exclusions().contains("com.test:excluded-lib")));
        assertTrue(module.nodes().stream()
                .anyMatch(n -> n.coordinate().artifactId().equals("managed-lib")
                        && "3.0".equals(n.coordinate().version())
                        && "3.0".equals(n.managedByVersion())));
    }

    @Test
    void shouldResolveDifferentGraphsForDifferentGeneratedContexts() throws Exception {
        installSimplePom("com.test", "jdk17-driver", "1.0");
        installSimplePom("com.test", "jdk21-driver", "2.0");

        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>profile-graph-app</artifactId>
                    <version>1.0</version>
                    <profiles>
                        <profile>
                            <id>p-jdk17</id>
                            <activation><jdk>17</jdk></activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.test</groupId>
                                    <artifactId>jdk17-driver</artifactId>
                                    <version>1.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                        <profile>
                            <id>p-jdk21</id>
                            <activation><jdk>21</jdk></activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.test</groupId>
                                    <artifactId>jdk21-driver</artifactId>
                                    <version>2.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        List<ContextDependencyGraph> graphs = service.resolveAllContextGraphs(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, appPom)),
                null,
                10,
                resolverConfig
        );

        assertTrue(graphs.stream().anyMatch(g ->
                g.buildContext().activeProfileIds().contains("p-jdk17")
                        && g.moduleGraphs().get(0).nodes().stream()
                        .anyMatch(n -> n.coordinate().artifactId().equals("jdk17-driver"))));
        assertTrue(graphs.stream().anyMatch(g ->
                g.buildContext().activeProfileIds().contains("p-jdk21")
                        && g.moduleGraphs().get(0).nodes().stream()
                        .anyMatch(n -> n.coordinate().artifactId().equals("jdk21-driver"))));
    }

    @Test
    void shouldReportUnresolvedArtifactsAndMarkGraphIncomplete() throws Exception {
        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>missing-dep-app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>does-not-exist</artifactId>
                            <version>9.9.9</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        List<ContextDependencyGraph> graphs = service.resolveAllContextGraphs(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, appPom)),
                null,
                10,
                resolverConfig
        );

        ContextDependencyGraph graph = graphs.get(0);
        assertFalse(graph.complete());
        ModuleDependencyGraph module = graph.moduleGraphs().get(0);
        assertFalse(module.complete());
        assertTrue(module.unresolvedArtifacts().stream()
                .anyMatch(u -> u.coordinates().contains("does-not-exist")));
        assertTrue(module.diagnostics().stream()
                .anyMatch(d -> d.message().contains("does-not-exist")));
    }

    private void installSimplePom(String groupId, String artifactId, String version)
            throws IOException {
        installPom(groupId, artifactId, version, """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>%s</groupId>
                    <artifactId>%s</artifactId>
                    <version>%s</version>
                </project>
                """.formatted(groupId, artifactId, version));
    }

    private void installPom(String groupId, String artifactId, String version, String pomXml)
            throws IOException {
        Path dir = localRepo.resolve(groupId.replace('.', '/'))
                .resolve(artifactId)
                .resolve(version);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(artifactId + "-" + version + ".pom"), pomXml);
    }
}
