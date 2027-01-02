package com.upgradeguard.analysis.controller;

import com.upgradeguard.analysis.service.AnalysisOrchestrationService;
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
import com.upgradeguard.impact.risk.service.UpgradeRiskAssessor;
import com.upgradeguard.impact.signature.service.ImpactSignatureGenerator;
import com.upgradeguard.impact.signature.service.ImpactSignatureService;
import com.upgradeguard.upgrade.service.MavenPomVersionUpdater;
import com.upgradeguard.upgrade.service.UpgradeSimulationService;
import com.upgradeguard.validation.service.ContainerCommandExecutor;
import com.upgradeguard.validation.service.DockerMavenValidationRunner;
import com.upgradeguard.validation.service.DockerValidationCommandBuilder;
import com.upgradeguard.security.AuthenticatedUser;
import com.upgradeguard.validation.service.ValidationResultClassifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AnalysisControllerTest {

    private static final AuthenticatedUser TEST_USER = new AuthenticatedUser(
            UUID.fromString("00000000-0000-0000-0000-0000000000a1"),
            "owner@example.com", "hash", "Owner", "USER", true
    );

    @TempDir
    Path localRepo;

    private MockMvc mockMvc;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @BeforeEach
    void setUp() {
        ContainerCommandExecutor stub = new ContainerCommandExecutor() {
            @Override public boolean isDockerAvailable() { return true; }
            @Override public ExecutionOutcome execute(String c, List<String> cmd, long t) {
                return new ExecutionOutcome(0, "BUILD SUCCESS", 15, false, false, false, null);
            }
            @Override public boolean forceRemoveContainer(String c) { return true; }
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
                null, null, profileDiscovery, activationEvaluator, contextGenerator, graphService
        );
        MavenPomVersionUpdater updater = new MavenPomVersionUpdater(modelBuilder);
        UpgradeSimulationService simulationService = new UpgradeSimulationService(null, null, apiService, updater);
        GraphComparisonService comparisonService = new GraphComparisonService(simulationService, new DependencyGraphComparator());
        ImpactSignatureService signatureService = new ImpactSignatureService(comparisonService, new ImpactSignatureGenerator());
        ContextReductionService reductionService = new ContextReductionService(signatureService, new BuildContextReducer());
        DockerMavenValidationRunner runner = new DockerMavenValidationRunner(
                stub, new DockerValidationCommandBuilder(), new ValidationResultClassifier()
        );
        AnalysisOrchestrationService service = new AnalysisOrchestrationService(
                null, null, apiService, updater, comparisonService,
                signatureService, reductionService, runner, new UpgradeRiskAssessor(),
                null, null, null,
                new com.upgradeguard.validation.service.ManagedRepositoryPathResolver(localRepo.getParent().toString()),
                new com.upgradeguard.validation.service.ValidationQuotaGuard()
        );

        mockMvc = MockMvcBuilders.standaloneSetup(new AnalysisController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldRunEndToEndAnalysisViaPostEndpoint() throws Exception {
        for (String v : new String[]{"1.0", "2.0"}) {
            Path dir = localRepo.resolve("com/test/lib/" + v);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("lib-" + v + ".pom"), """
                    <project xmlns="http://maven.apache.org/POM/4.0.0">
                        <modelVersion>4.0.0</modelVersion>
                        <groupId>com.test</groupId>
                        <artifactId>lib</artifactId>
                        <version>%s</version>
                    </project>
                    """.formatted(v));
        }

        String repoId = localRepo.getFileName().toString();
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
                  "managedRepositoryId": "%s"
                }
                """.formatted(repoId);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(TEST_USER, null, TEST_USER.getAuthorities())
        );

        mockMvc.perform(post("/api/analysis/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisId").isNotEmpty())
                .andExpect(jsonPath("$.overallStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.riskAssessment.riskCategory").value("LOW"))
                .andExpect(jsonPath("$.stageExecutions").isArray())
                .andExpect(jsonPath("$.contextSummary.totalContexts").value(1));
    }

    @Test
    void shouldRejectInvalidAnalysisRequest() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(TEST_USER, null, TEST_USER.getAuthorities())
        );
        mockMvc.perform(post("/api/analysis/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upgrades\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"));
    }

    @Test
    void shouldRejectUnauthenticatedAnalysisRun() throws Exception {
        SecurityContextHolder.clearContext();
        mockMvc.perform(post("/api/analysis/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"upgrades\":[{\"groupId\":\"com.test\",\"artifactId\":\"lib\",\"targetVersion\":\"2.0\"}]}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }
}
