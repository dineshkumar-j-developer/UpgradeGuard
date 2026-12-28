package com.upgradeguard.dependency.controller;

import com.upgradeguard.common.exception.GlobalExceptionHandler;
import com.upgradeguard.dependency.discovery.DependencyDiscoveryResult;
import com.upgradeguard.dependency.discovery.DependencyDiscoveryService;
import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.dependency.discovery.MavenProfileActivationEvaluator;
import com.upgradeguard.dependency.discovery.MavenProfileDefinition;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import com.upgradeguard.dependency.graph.ContextDependencyGraphService;
import com.upgradeguard.dependency.graph.MavenDependencyGraphResolver;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DependencyDiscoveryControllerTest {

    @TempDir
    Path localRepo;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        DependencyDiscoveryService stubDiscoveryService = new DependencyDiscoveryService(
                null, null, null, null, null
        ) {
            @Override
            public DependencyDiscoveryResult parseDependencies(String repositoryUrl) throws IOException {
                if (repositoryUrl.contains("io-fail")) {
                    throw new IOException("Cannot access https://user:topsecret@github.example.com/repo");
                }
                return new DependencyDiscoveryResult(List.of(), List.of(), List.of(), List.of());
            }

            @Override
            public List<MavenProfileDefinition> discoverProfiles(String repositoryUrl) {
                return List.of(new MavenProfileDefinition(
                        "pom.xml", "sample-profile", true, false,
                        "21", null, null, null, null,
                        null, null, false, false, null, null
                ));
            }
        };

        MavenProfileDiscovery profileDiscovery = new MavenProfileDiscovery();
        MavenProfileActivationEvaluator activationEvaluator = new MavenProfileActivationEvaluator();
        MavenBuildContextGenerator contextGenerator = new MavenBuildContextGenerator(activationEvaluator);
        MavenEffectiveModelBuilder modelBuilder = new MavenEffectiveModelBuilder(profileDiscovery, activationEvaluator);
        MavenDependencyGraphResolver graphResolver = new MavenDependencyGraphResolver();
        ContextDependencyGraphService graphService = new ContextDependencyGraphService(
                profileDiscovery, contextGenerator, modelBuilder, graphResolver
        );
        DependencyContextGraphApiService apiService = new DependencyContextGraphApiService(
                stubDiscoveryService,
                null,
                profileDiscovery,
                activationEvaluator,
                contextGenerator,
                graphService
        );

        DependencyDiscoveryController controller =
                new DependencyDiscoveryController(stubDiscoveryService, apiService);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldReturnGeneratedContextsViaPostEndpoint() throws Exception {
        String body = """
                {
                  "buildFiles": [
                    {
                      "filePath": "pom.xml",
                      "content": "<project xmlns=\\"http://maven.apache.org/POM/4.0.0\\"><modelVersion>4.0.0</modelVersion><groupId>com.example</groupId><artifactId>demo</artifactId><version>1.0.0</version><profiles><profile><id>jdk17</id><activation><jdk>17</jdk></activation></profile></profiles></project>"
                    }
                  ],
                  "maxContexts": 8
                }
                """;

        mockMvc.perform(post("/api/dependencies/contexts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxContextsLimit").value(8))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.discoveredProfiles[0].profileId").value("jdk17"))
                .andExpect(jsonPath("$.contexts").isArray());
    }

    @Test
    void shouldReturnOfflineDependencyGraphsViaPostEndpoint() throws Exception {
        Path libDir = localRepo.resolve("com/test/hello/1.0");
        Files.createDirectories(libDir);
        Files.writeString(libDir.resolve("hello-1.0.pom"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>hello</artifactId>
                    <version>1.0</version>
                </project>
                """);

        String escapedRepo = localRepo.toString().replace("\\", "\\\\");
        String body = """
                {
                  "buildFiles": [
                    {
                      "filePath": "pom.xml",
                      "content": "<project xmlns=\\"http://maven.apache.org/POM/4.0.0\\"><modelVersion>4.0.0</modelVersion><groupId>com.test</groupId><artifactId>app</artifactId><version>1.0</version><dependencies><dependency><groupId>com.test</groupId><artifactId>hello</artifactId><version>1.0</version></dependency></dependencies></project>"
                    }
                  ],
                  "offline": true,
                  "localRepositoryPath": "%s"
                }
                """.formatted(escapedRepo);

        mockMvc.perform(post("/api/dependencies/graphs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalContexts").value(1))
                .andExpect(jsonPath("$.summary.completeGraphs").value(1))
                .andExpect(jsonPath("$.contexts[0].resolutionStatus").value("COMPLETE"))
                .andExpect(jsonPath("$.contexts[0].moduleGraphs[0].nodes[0].artifactId").value("hello"));
    }

    @Test
    void shouldReturnBadRequestForMissingProjectInfoOrInvalidMaxContexts() throws Exception {
        mockMvc.perform(post("/api/dependencies/contexts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid Request"));

        mockMvc.perform(post("/api/dependencies/graphs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"buildFiles\":[{\"filePath\":\"pom.xml\",\"content\":\"<project/>\"}],\"maxContexts\":99}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"));
    }

    @Test
    void shouldKeepExistingParseAndProfilesEndpointsWorkingAndRedactIoErrors() throws Exception {
        mockMvc.perform(get("/api/dependencies/parse")
                        .param("repositoryUrl", "https://github.com/example/repo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dependencies").isArray());

        mockMvc.perform(get("/api/dependencies/profiles")
                        .param("repositoryUrl", "https://github.com/example/repo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].profileId").value("sample-profile"));

        mockMvc.perform(get("/api/dependencies/parse")
                        .param("repositoryUrl", "https://github.com/example/io-fail"))
                .andExpect(status().isBadGateway())
                .andExpect(content().string(not(containsString("topsecret"))))
                .andExpect(content().string(containsString("***:***")));
    }
}
