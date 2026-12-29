package com.upgradeguard.impact.comparison.controller;

import com.upgradeguard.common.exception.GlobalExceptionHandler;
import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.dependency.discovery.MavenProfileActivationEvaluator;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import com.upgradeguard.dependency.graph.ContextDependencyGraphService;
import com.upgradeguard.dependency.graph.MavenDependencyGraphResolver;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.impact.comparison.service.DependencyGraphComparator;
import com.upgradeguard.impact.comparison.service.GraphComparisonService;
import com.upgradeguard.upgrade.service.MavenPomVersionUpdater;
import com.upgradeguard.upgrade.service.UpgradeSimulationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GraphComparisonControllerTest {

    @TempDir
    Path localRepo;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        MavenProfileDiscovery profileDiscovery = new MavenProfileDiscovery();
        MavenProfileActivationEvaluator activationEvaluator = new MavenProfileActivationEvaluator();
        MavenBuildContextGenerator contextGenerator = new MavenBuildContextGenerator(activationEvaluator);
        MavenEffectiveModelBuilder modelBuilder = new MavenEffectiveModelBuilder(profileDiscovery, activationEvaluator);
        MavenDependencyGraphResolver graphResolver = new MavenDependencyGraphResolver();
        ContextDependencyGraphService graphService = new ContextDependencyGraphService(
                profileDiscovery, contextGenerator, modelBuilder, graphResolver
        );
        DependencyContextGraphApiService apiService = new DependencyContextGraphApiService(
                null, null, profileDiscovery, activationEvaluator, contextGenerator, graphService
        );
        MavenPomVersionUpdater updater = new MavenPomVersionUpdater(modelBuilder);
        UpgradeSimulationService simulationService =
                new UpgradeSimulationService(null, null, apiService, updater);
        GraphComparisonService comparisonService =
                new GraphComparisonService(simulationService, new DependencyGraphComparator());

        mockMvc = MockMvcBuilders.standaloneSetup(new GraphComparisonController(comparisonService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldCompareBeforeAndAfterGraphsAcrossMultipleBuildContexts() throws Exception {
        installPom("com.test", "lib", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>lib</artifactId>
                    <version>1.0</version>
                </project>
                """);
        installPom("com.test", "lib", "2.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>lib</artifactId>
                    <version>2.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>extra-transitive</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """);
        installPom("com.test", "extra-transitive", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>extra-transitive</artifactId>
                    <version>1.0</version>
                </project>
                """);
        installPom("com.test", "jdk17-only", "1.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>jdk17-only</artifactId>
                    <version>1.0</version>
                </project>
                """);

        String escapedRepo = localRepo.toString().replace("\\", "\\\\");
        String body = """
                {
                  "buildFiles": [
                    {
                      "filePath": "pom.xml",
                      "content": "<project xmlns=\\"http://maven.apache.org/POM/4.0.0\\"><modelVersion>4.0.0</modelVersion><groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version><dependencies><dependency><groupId>com.test</groupId><artifactId>lib</artifactId><version>1.0</version></dependency></dependencies><profiles><profile><id>p17</id><activation><jdk>17</jdk></activation><dependencies><dependency><groupId>com.test</groupId><artifactId>jdk17-only</artifactId><version>1.0</version></dependency></dependencies></profile></profiles></project>"
                    }
                  ],
                  "upgrades": [
                    {
                      "groupId": "com.test",
                      "artifactId": "lib",
                      "targetVersion": "2.0"
                    }
                  ],
                  "jdkVersions": ["17", "21"],
                  "offline": true,
                  "localRepositoryPath": "%s"
                }
                """.formatted(escapedRepo);

        mockMvc.perform(post("/api/impact/compare")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.simulationStatus").value("SIMULATED"))
                .andExpect(jsonPath("$.summary.totalContexts").value(2))
                .andExpect(jsonPath("$.summary.changedContexts").value(2))
                .andExpect(jsonPath("$.summary.versionChanges").value(2))
                .andExpect(jsonPath("$.summary.addedDependencies").value(2))
                .andExpect(jsonPath("$.contexts[0].comparisonConfidence").value("FULL"))
                .andExpect(jsonPath("$.contexts[1].comparisonConfidence").value("FULL"));
    }

    @Test
    void shouldRejectInvalidCompareRequest() throws Exception {
        mockMvc.perform(post("/api/impact/compare")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upgrades\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"));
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
