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

    @Test
    void shouldOmitOptionalTransitiveAndApplyFirstDeclarationAndScopePropagation() throws Exception {
        // lib-a:1.0 -> shared:1.0 (depth 2, declared first), opt-lib:1.0 (optional)
        installPom("com.test", "lib-a", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>lib-a</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>shared</artifactId>
                            <version>1.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>opt-lib</artifactId>
                            <version>1.0</version>
                            <optional>true</optional>
                        </dependency>
                    </dependencies>
                </project>
                """);
        // lib-b:1.0 -> shared:2.0 (depth 2, declared second)
        installPom("com.test", "lib-b", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>lib-b</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>shared</artifactId>
                            <version>2.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        installSimplePom("com.test", "shared", "1.0");
        installSimplePom("com.test", "shared", "2.0");
        installSimplePom("com.test", "opt-lib", "1.0");

        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>mediation-details-app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>lib-a</artifactId>
                            <version>1.0</version>
                            <scope>runtime</scope>
                        </dependency>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>lib-b</artifactId>
                            <version>1.0</version>
                            <scope>runtime</scope>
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
        // Optional transitive dependency must be omitted.
        assertFalse(module.nodes().stream()
                .anyMatch(n -> n.coordinate().artifactId().equals("opt-lib")));
        // First declaration wins at equal depth (shared:1.0 over shared:2.0).
        DependencyGraphNode sharedNode = module.nodes().stream()
                .filter(n -> n.coordinate().artifactId().equals("shared"))
                .findFirst()
                .orElseThrow();
        assertEquals("1.0", sharedNode.coordinate().version());
        assertEquals("runtime", sharedNode.scope());
        assertEquals(2, sharedNode.depth());
        assertTrue(module.versionConflicts().stream()
                .anyMatch(c -> c.versionlessKey().equals("com.test:shared:jar")
                        && "1.0".equals(c.selectedVersion())
                        && "2.0".equals(c.overriddenVersion())
                        && "FIRST_DECLARATION".equals(c.reason())));
    }

    @Test
    void shouldPreservePartialGraphForMissingTransitiveAndInvalidDescriptor() throws Exception {
        installPom("com.test", "good-lib", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>good-lib</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>missing-transitive</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        installPom("com.test", "corrupt-lib", "1.0", "<project><broken></project>");

        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>partial-graph-app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>good-lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>corrupt-lib</artifactId>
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

        ContextDependencyGraph graph = graphs.get(0);
        assertFalse(graph.complete());
        ModuleDependencyGraph module = graph.moduleGraphs().get(0);
        assertFalse(module.complete());
        // Good direct node is preserved as resolved.
        assertTrue(module.nodes().stream()
                .anyMatch(n -> n.coordinate().artifactId().equals("good-lib") && n.resolved()));
        // Corrupt and missing transitive artifacts are reported as unresolved.
        assertTrue(module.unresolvedArtifacts().stream()
                .anyMatch(u -> u.coordinates().contains("missing-transitive")));
        assertTrue(module.unresolvedArtifacts().stream()
                .anyMatch(u -> u.coordinates().contains("corrupt-lib")));
        assertTrue(module.nodes().stream()
                .filter(n -> n.coordinate().artifactId().equals("corrupt-lib"))
                .noneMatch(DependencyGraphNode::resolved));
    }

    @Test
    void shouldKeepSeparateModuleGraphsForMultiModuleProjectWithImportedBom() throws Exception {
        installPom("com.test", "corp-bom", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>corp-bom</artifactId>
                    <version>1.0</version>
                    <packaging>pom</packaging>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.test</groupId>
                                <artifactId>bom-lib</artifactId>
                                <version>4.2.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """);
        installSimplePom("com.test", "bom-lib", "4.2.0");
        installSimplePom("com.test", "mod-a-only", "1.0");
        installSimplePom("com.test", "mod-b-only", "1.0");

        String rootPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>multi-root</artifactId>
                    <version>1.0</version>
                    <packaging>pom</packaging>
                    <modules>
                        <module>mod-a</module>
                        <module>mod-b</module>
                    </modules>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.test</groupId>
                                <artifactId>corp-bom</artifactId>
                                <version>1.0</version>
                                <type>pom</type>
                                <scope>import</scope>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """;
        String modAPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.test</groupId>
                        <artifactId>multi-root</artifactId>
                        <version>1.0</version>
                        <relativePath>../pom.xml</relativePath>
                    </parent>
                    <artifactId>mod-a</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>bom-lib</artifactId>
                        </dependency>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>mod-a-only</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;
        String modBPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.test</groupId>
                        <artifactId>multi-root</artifactId>
                        <version>1.0</version>
                        <relativePath>../pom.xml</relativePath>
                    </parent>
                    <artifactId>mod-b</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>mod-b-only</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        List<ContextDependencyGraph> graphs = service.resolveAllContextGraphs(
                List.of(
                        new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, rootPom),
                        new BuildFileContent("pom.xml", "mod-a/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, modAPom),
                        new BuildFileContent("pom.xml", "mod-b/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, modBPom)
                ),
                null,
                10,
                resolverConfig
        );

        assertEquals(1, graphs.size());
        ContextDependencyGraph ctxGraph = graphs.get(0);
        assertTrue(ctxGraph.complete());
        assertEquals(3, ctxGraph.moduleGraphs().size());

        ModuleDependencyGraph modA = ctxGraph.moduleGraphs().stream()
                .filter(m -> "mod-a/pom.xml".equals(m.sourceFile()))
                .findFirst().orElseThrow();
        ModuleDependencyGraph modB = ctxGraph.moduleGraphs().stream()
                .filter(m -> "mod-b/pom.xml".equals(m.sourceFile()))
                .findFirst().orElseThrow();

        assertTrue(modA.nodes().stream().anyMatch(n -> "bom-lib".equals(n.coordinate().artifactId())
                && "4.2.0".equals(n.coordinate().version())));
        assertTrue(modA.nodes().stream().anyMatch(n -> "mod-a-only".equals(n.coordinate().artifactId())));
        assertFalse(modA.nodes().stream().anyMatch(n -> "mod-b-only".equals(n.coordinate().artifactId())));
        assertTrue(modB.nodes().stream().anyMatch(n -> "mod-b-only".equals(n.coordinate().artifactId())));
        assertFalse(modB.nodes().stream().anyMatch(n -> "mod-a-only".equals(n.coordinate().artifactId())));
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
