package com.upgradeguard.dependency.service;

import com.upgradeguard.dependency.discovery.DependencyDiscoveryService;
import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.dependency.discovery.MavenProfileActivationEvaluator;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import com.upgradeguard.dependency.dto.BuildContextGenerationResponse;
import com.upgradeguard.dependency.dto.BuildContextRequest;
import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.dto.ContextGraphResponse;
import com.upgradeguard.dependency.dto.DependencyGraphRequest;
import com.upgradeguard.dependency.dto.DependencyGraphResponse;
import com.upgradeguard.dependency.dto.ModuleGraphResponse;
import com.upgradeguard.dependency.dto.OperatingSystemInput;
import com.upgradeguard.dependency.graph.ContextDependencyGraphService;
import com.upgradeguard.dependency.graph.MavenDependencyGraphResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DependencyContextGraphApiServiceTest {

    @TempDir
    Path localRepo;

    private DependencyContextGraphApiService apiService;

    @BeforeEach
    void setUp() {
        MavenProfileDiscovery profileDiscovery = new MavenProfileDiscovery();
        MavenProfileActivationEvaluator activationEvaluator = new MavenProfileActivationEvaluator();
        MavenBuildContextGenerator contextGenerator = new MavenBuildContextGenerator(activationEvaluator);
        MavenEffectiveModelBuilder modelBuilder = new MavenEffectiveModelBuilder(profileDiscovery, activationEvaluator);
        MavenDependencyGraphResolver graphResolver = new MavenDependencyGraphResolver();
        ContextDependencyGraphService graphService = new ContextDependencyGraphService(
                profileDiscovery,
                contextGenerator,
                modelBuilder,
                graphResolver
        );
        apiService = new DependencyContextGraphApiService(
                null,
                null,
                profileDiscovery,
                activationEvaluator,
                contextGenerator,
                graphService
        );
    }

    @Test
    void shouldGenerateContextsAutomaticallyFromBuildFiles() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>ctx-api</artifactId>
                    <version>1.0.0</version>
                    <profiles>
                        <profile>
                            <id>jdk17</id>
                            <activation><jdk>17</jdk></activation>
                        </profile>
                        <profile>
                            <id>linux</id>
                            <activation><os><family>unix</family></os></activation>
                        </profile>
                    </profiles>
                </project>
                """;

        BuildContextRequest request = new BuildContextRequest(
                null,
                List.of(new BuildFileInput("pom.xml", pom)),
                null,
                null,
                null,
                null,
                null,
                null,
                10
        );

        BuildContextGenerationResponse response = apiService.generateContexts(request);

        assertEquals(2, response.discoveredProfiles().size());
        assertFalse(response.truncated());
        assertEquals(10, response.maxContextsLimit());
        assertTrue(response.contexts().stream().anyMatch(c -> c.activeProfiles().contains("jdk17")));
        assertTrue(response.contexts().stream().anyMatch(c -> c.activeProfiles().contains("linux")));
    }

    @Test
    void shouldApplyTargetedJdkOsPropertiesAndExplicitProfiles() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>targeted-api</artifactId>
                    <version>1.0.0</version>
                    <profiles>
                        <profile>
                            <id>jdk17</id>
                            <activation><jdk>17</jdk></activation>
                        </profile>
                        <profile>
                            <id>prod</id>
                            <activation><property><name>env</name><value>prod</value></property></activation>
                        </profile>
                        <profile>
                            <id>ci</id>
                        </profile>
                        <profile>
                            <id>default-prof</id>
                            <activation><activeByDefault>true</activeByDefault></activation>
                        </profile>
                    </profiles>
                </project>
                """;

        BuildContextRequest request = new BuildContextRequest(
                null,
                List.of(new BuildFileInput("pom.xml", pom)),
                List.of("17", "21"),
                List.of(new OperatingSystemInput("Linux", "unix", "amd64", null)),
                Map.of("env", "prod"),
                Set.of("ci"),
                Set.of("default-prof"),
                null,
                16
        );

        BuildContextGenerationResponse response = apiService.generateContexts(request);

        assertEquals(2, response.contexts().size());
        assertTrue(response.contexts().stream().anyMatch(c ->
                "17".equals(c.jdkVersion())
                        && c.activeProfiles().contains("jdk17")
                        && c.activeProfiles().contains("prod")
                        && c.activeProfiles().contains("ci")
                        && c.inactiveProfiles().contains("default-prof")));
        assertTrue(response.contexts().stream().anyMatch(c ->
                "21".equals(c.jdkVersion())
                        && !c.activeProfiles().contains("jdk17")
                        && c.activeProfiles().contains("prod")
                        && c.activeProfiles().contains("ci")));
    }

    @Test
    void shouldResolveMultiModuleGraphsOfflineAndClassifyPartialResolution() throws Exception {
        installSimplePom("com.test", "ok-lib", "1.0");

        String rootPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>root</artifactId>
                    <version>1.0</version>
                    <packaging>pom</packaging>
                    <modules>
                        <module>mod-ok</module>
                        <module>mod-partial</module>
                    </modules>
                </project>
                """;
        String modOkPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.test</groupId>
                        <artifactId>root</artifactId>
                        <version>1.0</version>
                        <relativePath>../pom.xml</relativePath>
                    </parent>
                    <artifactId>mod-ok</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>ok-lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;
        String modPartialPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.test</groupId>
                        <artifactId>root</artifactId>
                        <version>1.0</version>
                        <relativePath>../pom.xml</relativePath>
                    </parent>
                    <artifactId>mod-partial</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>ok-lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>missing-lib</artifactId>
                            <version>9.9</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        DependencyGraphRequest request = new DependencyGraphRequest(
                null,
                List.of(
                        new BuildFileInput("pom.xml", rootPom),
                        new BuildFileInput("mod-ok/pom.xml", modOkPom),
                        new BuildFileInput("mod-partial/pom.xml", modPartialPom)
                ),
                null,
                null,
                null,
                null,
                null,
                null,
                true,
                localRepo.toString(),
                10
        );

        DependencyGraphResponse response = apiService.resolveGraphs(request);

        assertEquals(1, response.summary().totalContexts());
        assertEquals(3, response.summary().totalModules());
        assertEquals(2, response.summary().completeGraphs());
        assertEquals(1, response.summary().partialGraphs());
        assertEquals(0, response.summary().failedGraphs());

        ContextGraphResponse ctx = response.contexts().get(0);
        assertFalse(ctx.complete());
        assertEquals("PARTIAL", ctx.resolutionStatus());

        ModuleGraphResponse partial = ctx.moduleGraphs().stream()
                .filter(m -> "mod-partial/pom.xml".equals(m.sourceFile()))
                .findFirst().orElseThrow();
        assertFalse(partial.complete());
        assertEquals("PARTIAL", partial.resolutionStatus());
        assertTrue(partial.nodes().stream().anyMatch(n -> "ok-lib".equals(n.artifactId()) && n.resolved()));
        assertTrue(partial.unresolvedArtifacts().stream().anyMatch(u -> u.coordinates().contains("missing-lib")));
    }

    @Test
    void shouldRejectMissingInputAndPathTraversalAndRedactCredentials() {
        assertThrows(
                IllegalArgumentException.class,
                () -> apiService.generateContexts(
                        new BuildContextRequest(null, List.of(), null, null, null, null, null, null, null)
                )
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> apiService.generateContexts(
                        new BuildContextRequest(null, List.of(new BuildFileInput("../pom.xml", "<project/>")), null, null, null, null, null, null, null)
                )
        );
        assertThrows(
                IllegalArgumentException.class,
                () -> apiService.resolveGraphs(
                        new DependencyGraphRequest(null, List.of(new BuildFileInput("pom.xml", "<project/>")), null, null, null, null, null, null, true, localRepo.resolve("nonexistent").toString(), 5)
                )
        );

        String redacted = DependencyContextGraphApiService.sanitize(
                "Failed to fetch https://alice:secretPass@repo.example.com/pom.xml with Bearer my-jwt-token"
        );
        assertFalse(redacted.contains("secretPass"));
        assertFalse(redacted.contains("my-jwt-token"));
        assertTrue(redacted.contains("https://***:***@repo.example.com/pom.xml"));
        assertTrue(redacted.contains("Bearer ***"));
    }

    private void installSimplePom(String groupId, String artifactId, String version)
            throws IOException {
        Path dir = localRepo.resolve(groupId.replace('.', '/'))
                .resolve(artifactId)
                .resolve(version);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(artifactId + "-" + version + ".pom"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>%s</groupId>
                    <artifactId>%s</artifactId>
                    <version>%s</version>
                </project>
                """.formatted(groupId, artifactId, version));
    }
}
