package com.upgradeguard.impact.reduction.controller;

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
import com.upgradeguard.impact.reduction.service.BuildContextReducer;
import com.upgradeguard.impact.reduction.service.ContextReductionService;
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

class ContextReductionControllerTest {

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
        ContextReductionService reductionService =
                new ContextReductionService(signatureService, new BuildContextReducer());

        mockMvc = MockMvcBuilders.standaloneSetup(new ContextReductionController(reductionService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldReduceMatchingFullContextsToSingleRepresentative() throws Exception {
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

        mockMvc.perform(post("/api/impact/reduce")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.originalContextCount").value(2))
                .andExpect(jsonPath("$.summary.selectedRepresentativeCount").value(1))
                .andExpect(jsonPath("$.summary.reducedContextCount").value(1))
                .andExpect(jsonPath("$.summary.equivalentGroupCount").value(1))
                .andExpect(jsonPath("$.summary.allContextsCovered").value(true))
                .andExpect(jsonPath("$.groups[0].grouped").value(true))
                .andExpect(jsonPath("$.groups[0].representedCount").value(2));
    }

    @Test
    void shouldRetainNonComparableContextsSeparately() throws Exception {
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
                  "jdkVersions": ["17", "21"],
                  "offline": true,
                  "localRepositoryPath": "%s"
                }
                """.formatted(escapedRepo);

        mockMvc.perform(post("/api/impact/reduce")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.originalContextCount").value(2))
                .andExpect(jsonPath("$.summary.selectedRepresentativeCount").value(2))
                .andExpect(jsonPath("$.summary.reducedContextCount").value(0))
                .andExpect(jsonPath("$.summary.nonComparableContextCount").value(2))
                .andExpect(jsonPath("$.summary.allContextsCovered").value(true));
    }

    @Test
    void shouldRejectInvalidReductionRequest() throws Exception {
        mockMvc.perform(post("/api/impact/reduce")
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
