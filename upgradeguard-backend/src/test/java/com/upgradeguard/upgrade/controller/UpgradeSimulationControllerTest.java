package com.upgradeguard.upgrade.controller;

import com.upgradeguard.common.exception.GlobalExceptionHandler;
import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.dependency.discovery.MavenProfileActivationEvaluator;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import com.upgradeguard.dependency.graph.ContextDependencyGraphService;
import com.upgradeguard.dependency.graph.MavenDependencyGraphResolver;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.upgrade.service.MavenPomVersionUpdater;
import com.upgradeguard.upgrade.service.UpgradeSimulationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UpgradeSimulationControllerTest {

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

        mockMvc = MockMvcBuilders.standaloneSetup(new UpgradeSimulationController(simulationService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldSimulateUpgradeViaPostEndpoint() throws Exception {
        for (String version : new String[]{"1.0", "2.0"}) {
            Path dir = localRepo.resolve("com/test/lib/" + version);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("lib-" + version + ".pom"), """
                    <project xmlns="http://maven.apache.org/POM/4.0.0">
                        <modelVersion>4.0.0</modelVersion>
                        <groupId>com.test</groupId>
                        <artifactId>lib</artifactId>
                        <version>%s</version>
                    </project>
                    """.formatted(version));
        }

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
                      "targetVersion": "2.0"
                    }
                  ],
                  "offline": true,
                  "localRepositoryPath": "%s"
                }
                """.formatted(escapedRepo);

        mockMvc.perform(post("/api/upgrades/simulate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.simulationStatus").value("SIMULATED"))
                .andExpect(jsonPath("$.summary.appliedUpgrades").value(1))
                .andExpect(jsonPath("$.upgrades[0].status").value("APPLIED"))
                .andExpect(jsonPath("$.contexts[0].before.moduleGraphs[0].nodes[0].version").value("1.0"))
                .andExpect(jsonPath("$.contexts[0].after.moduleGraphs[0].nodes[0].version").value("2.0"));
    }

    @Test
    void shouldReturnBadRequestForInvalidSimulationRequests() throws Exception {
        mockMvc.perform(post("/api/upgrades/simulate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"buildFiles\":[{\"filePath\":\"pom.xml\",\"content\":\"<project/>\"}],\"upgrades\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"));

        mockMvc.perform(post("/api/upgrades/simulate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upgrades\":[{\"groupId\":\"com.a\",\"artifactId\":\"b\",\"targetVersion\":\"2.0\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid Request"));

        mockMvc.perform(post("/api/upgrades/simulate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid Request Body"));
    }
}
