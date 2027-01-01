package com.upgradeguard.validation.service;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyFileRole;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import com.upgradeguard.validation.dto.SnapshotKind;
import com.upgradeguard.validation.dto.ValidationEvidence;
import com.upgradeguard.validation.dto.ValidationResourceLimits;
import com.upgradeguard.validation.dto.ValidationResultStatus;
import com.upgradeguard.validation.dto.ValidationStage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DockerMavenValidationRunnerTest {

    private final ImpactSignature sampleCtx = new ImpactSignature(
            "ctx-1", "21", null, Map.of(), Set.of(), Set.of(),
            "SHA-256", "abc", "FULL", "COMPLETE", "COMPLETE",
            true, true, List.of(), "canonical"
    );

    private final List<BuildFileContent> files = List.of(
            new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, "<project/>")
    );

    @Test
    void shouldReturnInfrastructureFailedWhenDockerDaemonIsUnavailable() {
        ContainerCommandExecutor executor = new ContainerCommandExecutor() {
            @Override
            public boolean isDockerAvailable() {
                return false;
            }

            @Override
            public ExecutionOutcome execute(String containerName, List<String> command, long timeoutSeconds) {
                throw new AssertionError("Should not execute when daemon is unavailable");
            }

            @Override
            public boolean forceRemoveContainer(String containerName) {
                return true;
            }
        };

        DockerMavenValidationRunner runner = new DockerMavenValidationRunner(
                executor, new DockerValidationCommandBuilder(), new ValidationResultClassifier()
        );

        ValidationEvidence evidence = runner.runValidation(
                SnapshotKind.ORIGINAL, sampleCtx, files, null,
                List.of(ValidationStage.COMPILE), ValidationResourceLimits.defaults(true)
        );

        assertEquals(ValidationResultStatus.INFRASTRUCTURE_FAILED, evidence.status());
        assertTrue(evidence.errorSummary().toLowerCase().contains("unavailable"));
        assertTrue(evidence.cleanedUp());
    }

    @Test
    void shouldForceRemoveContainerOnTimeoutAndStartupFailure() {
        AtomicBoolean removedOnTimeout = new AtomicBoolean(false);
        ContainerCommandExecutor timeoutExecutor = new ContainerCommandExecutor() {
            @Override
            public boolean isDockerAvailable() {
                return true;
            }

            @Override
            public ExecutionOutcome execute(String containerName, List<String> command, long timeoutSeconds) {
                return new ExecutionOutcome(null, "hanging", 5000, true, false, false, "timed out");
            }

            @Override
            public boolean forceRemoveContainer(String containerName) {
                removedOnTimeout.set(true);
                return true;
            }
        };

        DockerMavenValidationRunner runner = new DockerMavenValidationRunner(
                timeoutExecutor, new DockerValidationCommandBuilder(), new ValidationResultClassifier()
        );

        ValidationEvidence evidence = runner.runValidation(
                SnapshotKind.UPGRADED, sampleCtx, files, null,
                List.of(ValidationStage.TEST), ValidationResourceLimits.defaults(true)
        );

        assertEquals(ValidationResultStatus.TIMED_OUT, evidence.status());
        assertTrue(removedOnTimeout.get());
        assertTrue(evidence.cleanedUp());
    }

    @Test
    void shouldRedactSecretsFromLogsAndReportStartupFailure() {
        ContainerCommandExecutor executor = new ContainerCommandExecutor() {
            @Override
            public boolean isDockerAvailable() {
                return true;
            }

            @Override
            public ExecutionOutcome execute(String containerName, List<String> command, long timeoutSeconds) {
                return new ExecutionOutcome(null, "https://bob:mySecret@repo.example.com", 20, false, false, true, "cannot start");
            }

            @Override
            public boolean forceRemoveContainer(String containerName) {
                return true;
            }
        };

        DockerMavenValidationRunner runner = new DockerMavenValidationRunner(
                executor, new DockerValidationCommandBuilder(), new ValidationResultClassifier()
        );

        ValidationEvidence evidence = runner.runValidation(
                SnapshotKind.ORIGINAL, sampleCtx, files, null,
                List.of(ValidationStage.COMPILE), ValidationResourceLimits.defaults(true)
        );

        assertEquals(ValidationResultStatus.INFRASTRUCTURE_FAILED, evidence.status());
        assertFalse(evidence.logs().contains("mySecret"));
        assertTrue(evidence.logs().contains("***:***"));
    }

    @Test
    void shouldRejectPathTraversalAndInvokeContainerLifecycleCallbacks() {
        List<BuildFileContent> traversalFiles = List.of(
                new BuildFileContent("pom.xml", "../escape/pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, "<project/>")
        );
        AtomicBoolean started = new AtomicBoolean(false);
        AtomicBoolean finished = new AtomicBoolean(false);
        AtomicBoolean cancelled = new AtomicBoolean(false);

        ContainerCommandExecutor executor = new ContainerCommandExecutor() {
            @Override public boolean isDockerAvailable() { return true; }
            @Override public ExecutionOutcome execute(String containerName, List<String> command, long timeoutSeconds) {
                return new ExecutionOutcome(0, "BUILD SUCCESS", 10, false, false, false, null);
            }
            @Override public boolean forceRemoveContainer(String containerName) {
                cancelled.set(true);
                return true;
            }
        };

        DockerMavenValidationRunner runner = new DockerMavenValidationRunner(
                executor, new DockerValidationCommandBuilder(), new ValidationResultClassifier()
        );

        ValidationEvidence rejected = runner.runValidation(
                SnapshotKind.ORIGINAL, sampleCtx, traversalFiles, null,
                List.of(ValidationStage.COMPILE), ValidationResourceLimits.defaults(true)
        );
        assertEquals(ValidationResultStatus.INFRASTRUCTURE_FAILED, rejected.status());
        assertTrue(rejected.errorSummary().toLowerCase().contains("unsafe"));

        runner.runValidation(
                SnapshotKind.ORIGINAL, sampleCtx, files, null,
                List.of(ValidationStage.COMPILE), ValidationResourceLimits.defaults(true),
                name -> started.set(true),
                name -> finished.set(true)
        );
        assertTrue(started.get());
        assertTrue(finished.get());
        assertTrue(runner.cancelContainer("upgradeguard-val-test"));
        assertTrue(cancelled.get());
    }
}
