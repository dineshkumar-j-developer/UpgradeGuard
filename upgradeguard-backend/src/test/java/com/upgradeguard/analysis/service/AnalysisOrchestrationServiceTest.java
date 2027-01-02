package com.upgradeguard.analysis.service;

import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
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
import com.upgradeguard.impact.risk.dto.RiskCategory;
import com.upgradeguard.impact.risk.service.UpgradeRiskAssessor;
import com.upgradeguard.impact.signature.service.ImpactSignatureGenerator;
import com.upgradeguard.impact.signature.service.ImpactSignatureService;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import com.upgradeguard.upgrade.service.MavenPomVersionUpdater;
import com.upgradeguard.upgrade.service.UpgradeSimulationService;
import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.service.ContainerCommandExecutor;
import com.upgradeguard.validation.service.DockerMavenValidationRunner;
import com.upgradeguard.validation.service.DockerValidationCommandBuilder;
import com.upgradeguard.validation.service.ValidationResultClassifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnalysisOrchestrationServiceTest {

    @TempDir
    Path localRepo;

    @Test
    void shouldRunSinglePassAnalysisAcrossMultipleContextsSuccessfully() throws Exception {
        installSimplePom("com.test", "lib", "1.0");
        installSimplePom("com.test", "lib", "2.0");
        installSimplePom("com.test", "jdk17-extra", "1.0");

        AnalysisOrchestrationService service = createService(passingExecutor());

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

        AnalysisResponse response = service.runAnalysis(new ValidationRequest(
                null,
                List.of(new BuildFileInput("pom.xml", pom)),
                List.of(new UpgradeProposalInput("com.test", "lib", "2.0", null, null, null, null)),
                List.of("17", "21"),
                null, null, null, null, null,
                true, localRepo.getFileName().toString(), 5,
                null, null
        ));

        assertNotNull(response.analysisId());
        assertEquals(AnalysisOverallStatus.COMPLETED, response.overallStatus());
        assertEquals(2, response.contextSummary().totalContexts());
        assertEquals(1, response.contextReduction().summary().selectedRepresentativeCount());
        assertEquals(2, response.validation().contextTraces().size());
        assertEquals(RiskCategory.LOW, response.riskAssessment().riskCategory());
        assertEquals(8, response.stageExecutions().size());
        assertTrue(response.compatibilityNote().contains("does NOT guarantee runtime compatibility"));
    }

    @Test
    void shouldReportPartiallyCompletedOnDockerInfraFailureAndTimeout() throws Exception {
        installSimplePom("com.test", "lib", "1.0");
        installSimplePom("com.test", "lib", "2.0");

        ContainerCommandExecutor unavailable = new ContainerCommandExecutor() {
            @Override public boolean isDockerAvailable() { return false; }
            @Override public ExecutionOutcome execute(String c, List<String> cmd, long t) { throw new AssertionError(); }
            @Override public boolean forceRemoveContainer(String c) { return true; }
        };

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

        AnalysisResponse infraRes = createService(unavailable).runAnalysis(new ValidationRequest(
                null, List.of(new BuildFileInput("pom.xml", pom)),
                List.of(new UpgradeProposalInput("com.test", "lib", "2.0", null, null, null, null)),
                null, null, null, null, null, null,
                true, localRepo.getFileName().toString(), 5, null, null
        ));

        assertEquals(AnalysisOverallStatus.PARTIALLY_COMPLETED, infraRes.overallStatus());
        assertEquals(RiskCategory.INSUFFICIENT_EVIDENCE, infraRes.riskAssessment().riskCategory());
        assertTrue(infraRes.unverifiedAreas().stream().anyMatch(u -> u.contains("INFRASTRUCTURE_FAILED")));

        ContainerCommandExecutor timeout = new ContainerCommandExecutor() {
            @Override public boolean isDockerAvailable() { return true; }
            @Override public ExecutionOutcome execute(String c, List<String> cmd, long t) {
                return new ExecutionOutcome(null, "", 1000, true, false, false, "timed out");
            }
            @Override public boolean forceRemoveContainer(String c) { return true; }
        };

        AnalysisResponse timeoutRes = createService(timeout).runAnalysis(new ValidationRequest(
                null, List.of(new BuildFileInput("pom.xml", pom)),
                List.of(new UpgradeProposalInput("com.test", "lib", "2.0", null, null, null, null)),
                null, null, null, null, null, null,
                true, localRepo.getFileName().toString(), 5, null, null
        ));

        assertEquals(AnalysisOverallStatus.PARTIALLY_COMPLETED, timeoutRes.overallStatus());
        assertEquals(RiskCategory.INSUFFICIENT_EVIDENCE, timeoutRes.riskAssessment().riskCategory());
        assertTrue(timeoutRes.unverifiedAreas().stream().anyMatch(u -> u.contains("TIMED_OUT")));
    }

    @Test
    void shouldReportFailedWhenUpgradeTargetDoesNotExistAndPartialForMissingUpgradedArtifact() throws Exception {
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

        AnalysisResponse missingTarget = createService(passingExecutor()).runAnalysis(new ValidationRequest(
                null, List.of(new BuildFileInput("pom.xml", pom)),
                List.of(new UpgradeProposalInput("com.missing", "nope", "2.0", null, null, null, null)),
                null, null, null, null, null, null,
                true, localRepo.getFileName().toString(), 5, null, null
        ));
        assertEquals(AnalysisOverallStatus.FAILED, missingTarget.overallStatus());

        AnalysisResponse missingArtifact = createService(passingExecutor()).runAnalysis(new ValidationRequest(
                null, List.of(new BuildFileInput("pom.xml", pom)),
                List.of(new UpgradeProposalInput("com.test", "lib", "9.9", null, null, null, null)),
                null, null, null, null, null, null,
                true, localRepo.getFileName().toString(), 5, null, null
        ));
        assertEquals(AnalysisOverallStatus.PARTIALLY_COMPLETED, missingArtifact.overallStatus());
        assertEquals(RiskCategory.INSUFFICIENT_EVIDENCE, missingArtifact.riskAssessment().riskCategory());
        assertTrue(missingArtifact.unverifiedAreas().stream()
                .anyMatch(u -> u.contains("UNAVAILABLE")));
    }

    @Test
    void shouldRunSourceAndApiCompatibilityAnalysisInEndToEndPipeline() throws Exception {
        javax.tools.JavaCompiler compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            return;
        }
        installCompiledLibJar("com.test", "apilib", "1.0",
                "com/test/Greeter.java",
                "package com.test; public class Greeter { public Greeter() {} public String greet() { return \"hi\"; } }");
        installCompiledLibJar("com.test", "apilib", "2.0",
                "com/test/Greeter.java",
                "package com.test; public class Greeter { public Greeter() {} public String hello() { return \"hi\"; } }");

        Path projectDir = localRepo.resolve("sample-app");
        Path srcDir = projectDir.resolve("src/main/java/com/app");
        Files.createDirectories(srcDir);
        Files.writeString(srcDir.resolve("Main.java"), """
                package com.app;
                import com.test.Greeter;
                public class Main {
                    public String run() {
                        Greeter g = new Greeter();
                        return g.greet();
                    }
                }
                """);

        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.test</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.test</groupId>
                            <artifactId>apilib</artifactId>
                            <version>1.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        AnalysisResponse response = createServiceWithApiAnalyzers(passingExecutor()).runAnalysis(new ValidationRequest(
                null,
                List.of(new BuildFileInput("pom.xml", pom)),
                List.of(new UpgradeProposalInput("com.test", "apilib", "2.0", null, null, null, null)),
                null, null, null, null, null,
                projectDir.toString(),
                true, localRepo.getFileName().toString(), 5,
                null, null
        ));

        assertNotNull(response.apiCompatibility());
        assertEquals(1, response.apiCompatibility().confirmedBreakingCount());
        assertTrue(response.stageExecutions().stream().anyMatch(s -> "SOURCE_AND_API_ANALYSIS".equals(s.stage())));
        assertEquals(RiskCategory.HIGH, response.riskAssessment().riskCategory());
        assertTrue(response.riskAssessment().explanation().contains("confirmedBreaking=1"));
    }

    private AnalysisOrchestrationService createServiceWithApiAnalyzers(ContainerCommandExecutor executor) {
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
                executor, new DockerValidationCommandBuilder(), new ValidationResultClassifier()
        );
        return new AnalysisOrchestrationService(
                null, null, apiService, updater, comparisonService,
                signatureService, reductionService, runner, new UpgradeRiskAssessor(),
                null,
                new com.upgradeguard.impact.analyzer.SourceCodeAnalyzer(),
                new com.upgradeguard.impact.analyzer.ApiUsageAnalyzer(
                        new com.upgradeguard.impact.analyzer.JarApiMetadataExtractor()),
                new com.upgradeguard.validation.service.ManagedRepositoryPathResolver(localRepo.getParent().toString()),
                new com.upgradeguard.validation.service.ValidationQuotaGuard()
        );
    }

    private void installCompiledLibJar(
            String groupId,
            String artifactId,
            String version,
            String relJavaPath,
            String source
    ) throws IOException {
        installSimplePom(groupId, artifactId, version);
        Path work = localRepo.resolve("tmp-" + artifactId + "-" + version);
        Path srcFile = work.resolve("src").resolve(relJavaPath);
        Path classesDir = work.resolve("classes");
        Files.createDirectories(srcFile.getParent());
        Files.createDirectories(classesDir);
        Files.writeString(srcFile, source);

        int exit = javax.tools.ToolProvider.getSystemJavaCompiler()
                .run(null, null, null, "-d", classesDir.toString(), srcFile.toString());
        assertEquals(0, exit);

        Path jarPath = localRepo.resolve(groupId.replace('.', '/')).resolve(artifactId).resolve(version)
                .resolve(artifactId + "-" + version + ".jar");
        try (java.io.OutputStream fos = Files.newOutputStream(jarPath);
             java.util.jar.JarOutputStream jos = new java.util.jar.JarOutputStream(fos)) {
            Files.walk(classesDir).filter(Files::isRegularFile).forEach(p -> {
                try {
                    String entry = classesDir.relativize(p).toString().replace('\\', '/');
                    jos.putNextEntry(new java.util.jar.JarEntry(entry));
                    jos.write(Files.readAllBytes(p));
                    jos.closeEntry();
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }

    private ContainerCommandExecutor passingExecutor() {
        return new ContainerCommandExecutor() {
            @Override public boolean isDockerAvailable() { return true; }
            @Override public ExecutionOutcome execute(String c, List<String> cmd, long t) {
                return new ExecutionOutcome(0, "BUILD SUCCESS", 15, false, false, false, null);
            }
            @Override public boolean forceRemoveContainer(String c) { return true; }
        };
    }

    private AnalysisOrchestrationService createService(ContainerCommandExecutor executor) {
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
                executor, new DockerValidationCommandBuilder(), new ValidationResultClassifier()
        );
        return new AnalysisOrchestrationService(
                null, null, apiService, updater, comparisonService,
                signatureService, reductionService, runner, new UpgradeRiskAssessor(),
                null, null, null,
                new com.upgradeguard.validation.service.ManagedRepositoryPathResolver(localRepo.getParent().toString()),
                new com.upgradeguard.validation.service.ValidationQuotaGuard()
        );
    }

    private void installSimplePom(String groupId, String artifactId, String version)
            throws IOException {
        Path dir = localRepo.resolve(groupId.replace('.', '/')).resolve(artifactId).resolve(version);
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
