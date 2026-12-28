package com.upgradeguard.impact.signature.controller;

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
import com.upgradeguard.impact.signature.service.ImpactSignatureGenerator;
import com.upgradeguard.impact.signature.service.ImpactSignatureService;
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

class ImpactSignatureControllerTest {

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
        ImpactSignatureService signatureService =
                new ImpactSignatureService(comparisonService, new ImpactSignatureGenerator());

        mockMvc = MockMvcBuilders.standaloneSetup(new ImpactSignatureController(signatureService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldGenerateIdenticalFullSignaturesForContextsWithSameImpact() throws Exception {
        installSimplePom("com.test", "lib", "1.0");
        installSimplePom("com.test", "lib", "2.0");
        installSimplePom("com.test", "jdk17-only", "1.0");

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

        mockMvc.perform(post("/api/impact/signatures")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.simulationStatus").value("SIMULATED"))
                .andExpect(jsonPath("$.summary.totalContexts").value(2))
                .andExpect(jsonPath("$.summary.fullConfidenceContexts").value(2))
                .andExpect(jsonPath("$.summary.distinctFullSignatures").value(1))
                .andExpect(jsonPath("$.signatures[0].algorithm").value("SHA-256"))
                .andExpect(jsonPath("$.signatures[0].comparable").value(true))
                .andExpect(jsonPath("$.signatures[1].comparable").value(true));
    }

    @Test
    void shouldReturnPartialConfidenceSignatureWhenAfterArtifactIsMissing() throws Exception {
        installSimplePom("com.test", "lib", "1.0");

        String escapedRepo = localRepo.toString().replace("\\", "\\\\");
        String body = """
                {
                  "buildFiles": [
                    {
                      "filePath": "pom.xml",
                      "content": "<project xmlns=\\"http://maven.apache.org/POM/4.0.0\\"><modelVersion>4.0.0</modelVersion><groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version><dependencies><dependency><groupId>com.test</groupId><artifactId>lib</artifactId><version>1.0</version></dependency></dependencies></project>"
                    }
                  ],
                  "upgrades": [
                    {
                      "groupId": "com.test",
                      "artifactId": "lib",
                      "targetVersion": "9.9"
                    }
                  ],
                  "offline": true,
                  "localRepositoryPath": "%s"
                }
                """.formatted(escapedRepo);

        mockMvc.perform(post("/api/impact/signatures")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.partialConfidenceContexts").value(0))
                .andExpect(jsonPath("$.summary.unavailableConfidenceContexts").value(1))
                .andExpect(jsonPath("$.summary.distinctFullSignatures").value(0))
                .andExpect(jsonPath("$.signatures[0].comparable").value(false));
    }

    @Test
    void shouldRejectInvalidSignatureRequest() throws Exception {
        mockMvc.perform(post("/api/impact/signatures")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upgrades\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"));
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
