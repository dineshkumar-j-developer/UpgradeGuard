package com.upgradeguard.upgrade.service;

import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.dependency.discovery.MavenProfileActivationEvaluator;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.graph.ContextDependencyGraphService;
import com.upgradeguard.dependency.graph.MavenDependencyGraphResolver;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.upgrade.dto.ContextBeforeAfterResponse;
import com.upgradeguard.upgrade.dto.UpgradeApplicationStatus;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import com.upgradeguard.upgrade.dto.UpgradeSimulationResponse;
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

class UpgradeSimulationServiceTest {

    @TempDir
    Path localRepo;

    private UpgradeSimulationService simulationService;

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
        simulationService = new UpgradeSimulationService(null, null, apiService, updater);
    }

    @Test
    void shouldSimulateUpgradeAndProduceBeforeAndAfterGraphsWithoutMutatingOriginal() throws Exception {
        installSimplePom("com.test", "lib", "1.0");
        installSimplePom("com.test", "lib", "2.0");

        String originalPom = """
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
                </project>
                """;
        BuildFileInput input = new BuildFileInput("pom.xml", originalPom);

        UpgradeSimulationRequest request = new UpgradeSimulationRequest(
                null,
                List.of(input),
                List.of(new UpgradeProposalInput("com.test", "lib", "2.0", null, null, null, null)),
                null, null, null, null, null, null,
                true, localRepo.toString(), 5
        );

        UpgradeSimulationResponse response = simulationService.simulate(request);

        assertEquals("SIMULATED", response.simulationStatus());
        assertEquals(1, response.summary().appliedUpgrades());
        assertEquals(1, response.summary().beforeCompleteGraphs());
        assertEquals(1, response.summary().afterCompleteGraphs());
        assertTrue(response.compatibilityNote().contains("does NOT guarantee"));

        ContextBeforeAfterResponse pair = response.contexts().get(0);
        assertEquals(pair.before().contextId(), pair.after().contextId());
        assertEquals("1.0", pair.before().moduleGraphs().get(0).nodes().get(0).version());
        assertEquals("2.0", pair.after().moduleGraphs().get(0).nodes().get(0).version());
        assertTrue(originalPom.equals(input.content()));
    }

    @Test
    void shouldMarkSimulationPartialWhenUpgradedArtifactIsMissingInLocalRepo() throws Exception {
        installSimplePom("com.test", "lib", "1.0");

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
                </project>
                """;

        UpgradeSimulationResponse response = simulationService.simulate(
                new UpgradeSimulationRequest(
                        null,
                        List.of(new BuildFileInput("pom.xml", pom)),
                        List.of(new UpgradeProposalInput("com.test", "lib", "9.9", null, null, null, null)),
                        null, null, null, null, null, null,
                        true, localRepo.toString(), 5
                )
        );

        assertEquals("PARTIAL", response.simulationStatus());
        assertEquals(UpgradeApplicationStatus.APPLIED, response.upgrades().get(0).status());
        assertTrue(response.contexts().get(0).before().complete());
        assertFalse(response.contexts().get(0).after().complete());
        assertTrue(response.contexts().get(0).after().moduleGraphs().get(0).unresolvedArtifacts().stream()
                .anyMatch(u -> u.coordinates().contains("9.9")));
    }

    @Test
    void shouldMarkSimulationFailedWhenUpgradeProposalCannotBeFound() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                </project>
                """;

        UpgradeSimulationResponse response = simulationService.simulate(
                new UpgradeSimulationRequest(
                        null,
                        List.of(new BuildFileInput("pom.xml", pom)),
                        List.of(new UpgradeProposalInput("com.missing", "nope", "2.0", null, null, null, null)),
                        null, null, null, null, null, null,
                        true, localRepo.toString(), 5
                )
        );

        assertEquals("FAILED", response.simulationStatus());
        assertEquals(1, response.summary().notFoundUpgrades());
        assertEquals(0, response.summary().appliedUpgrades());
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
