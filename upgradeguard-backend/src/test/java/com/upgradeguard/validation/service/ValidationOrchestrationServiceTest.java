package com.upgradeguard.validation.service;

import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.dependency.discovery.MavenProfileActivationEvaluator;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.graph.ContextDependencyGraphService;
import com.upgradeguard.dependency.graph.MavenDependencyGraphResolver;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.impact.comparison.service.DependencyGraphComparator;
import com.upgradeguard.impact.comparison.service.GraphComparisonService;
import com.upgradeguard.impact.reduction.service.BuildContextReducer;
import com.upgradeguard.impact.reduction.service.ContextReductionService;
import com.upgradeguard.impact.signature.service.ImpactSignatureGenerator;
import com.upgradeguard.impact.signature.service.ImpactSignatureService;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import com.upgradeguard.upgrade.service.MavenPomVersionUpdater;
import com.upgradeguard.upgrade.service.UpgradeSimulationService;
import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.dto.ValidationResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValidationOrchestrationServiceTest {

    @TempDir
    Path localRepo;

    @Test
    void shouldValidateRepresentativesAndTraceAllOriginalContextsWithPartialOutcome() throws Exception {
        installSimplePom("com.test", "lib", "1.0");
        installSimplePom("com.test", "lib", "2.0");
        installSimplePom("com.test", "jdk17-extra", "1.0");

        AtomicInteger calls = new AtomicInteger();
        ContainerCommandExecutor stubExecutor = new ContainerCommandExecutor() {
            @Override
            public boolean isDockerAvailable() {
                return true;
            }

            @Override
            public ExecutionOutcome execute(String containerName, List<String> command, long timeoutSeconds) {
                int n = calls.incrementAndGet();
                // 1st rep: original PASS, upgraded COMPILE FAIL (regression)
                if (n == 1) return new ExecutionOutcome(0, "BUILD SUCCESS", 10, false, false, false, null);
                if (n == 2) return new ExecutionOutcome(1, "[ERROR] COMPILATION FAILURE", 10, false, false, false, null);
                // 2nd rep: original PASS, upgraded TIMEOUT (inconclusive)
                if (n == 3) return new ExecutionOutcome(0, "BUILD SUCCESS", 10, false, false, false, null);
                return new ExecutionOutcome(null, "", 1000, true, false, false, "timed out");
            }

            @Override
            public boolean forceRemoveContainer(String containerName) {
                return true;
            }
        };

        ValidationOrchestrationService service = createService(stubExecutor);

        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>lib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                    <profiles>
                        <profile>
                            <id>p17</id>
                            <activation><jdk>17</jdk></activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.test</groupId>
                                    <artifactId>jdk17-extra</artifactId>
                                    <version>1.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        ValidationResponse response = service.validate(new ValidationRequest(
                null,
                List.of(new BuildFileInput("pom.xml", pom)),
                List.of(new UpgradeProposalInput("com.test", "lib", "2.0", null, null, null, null)),
                List.of("17", "21"),
                null, null, null, null, null,
                true, localRepo.getFileName().toString(), 5,
                null, null
        ));

        // Both JDK 17 & 21 share the same FULL impact signature -> 1 representative, 2 traces.
        assertEquals(2, response.summary().totalOriginalContexts());
        assertEquals(1, response.summary().validatedRepresentativeContexts());
        assertEquals(1, response.summary().regressionCount());
        assertEquals("COMPLETED", response.overallStatus());
        assertEquals(2, response.contextTraces().size());
        assertTrue(response.contextTraces().stream()
                .allMatch(t -> "REGRESSION_DETECTED".equals(t.overallOutcome())));
    }

    private ValidationOrchestrationService createService(ContainerCommandExecutor executor) {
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
        DockerMavenValidationRunner runner = new DockerMavenValidationRunner(
                executor, new DockerValidationCommandBuilder(), new ValidationResultClassifier()
        );
        return new ValidationOrchestrationService(
                null, reductionService, updater, runner,
                new ManagedRepositoryPathResolver(localRepo.getParent().toString()),
                new ValidationQuotaGuard()
        );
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
