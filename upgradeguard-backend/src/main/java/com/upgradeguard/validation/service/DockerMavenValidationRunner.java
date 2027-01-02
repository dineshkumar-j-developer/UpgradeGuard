package com.upgradeguard.validation.service;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import com.upgradeguard.validation.dto.SnapshotKind;
import com.upgradeguard.validation.dto.ValidationEvidence;
import com.upgradeguard.validation.dto.ValidationResourceLimits;
import com.upgradeguard.validation.dto.ValidationResultStatus;
import com.upgradeguard.validation.dto.ValidationStage;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Runs isolated Maven validation inside a hardened Docker container for a single
 * snapshot and representative build context, guaranteeing cleanup of containers
 * and temporary directories on both success and failure.
 */
@Component
public class DockerMavenValidationRunner {

    private final ContainerCommandExecutor commandExecutor;
    private final DockerValidationCommandBuilder commandBuilder;
    private final ValidationResultClassifier resultClassifier;

    public DockerMavenValidationRunner(
            ContainerCommandExecutor commandExecutor,
            DockerValidationCommandBuilder commandBuilder,
            ValidationResultClassifier resultClassifier
    ) {
        this.commandExecutor = commandExecutor;
        this.commandBuilder = commandBuilder;
        this.resultClassifier = resultClassifier;
    }

    public ValidationEvidence runValidation(
            SnapshotKind snapshotKind,
            ImpactSignature contextSignature,
            List<BuildFileContent> snapshotFiles,
            Path optionalLocalRepoDir,
            List<ValidationStage> stages,
            ValidationResourceLimits limits
    ) {
        return runValidation(snapshotKind, contextSignature, snapshotFiles, optionalLocalRepoDir, stages, limits, null, null);
    }

    public ValidationEvidence runValidation(
            SnapshotKind snapshotKind,
            ImpactSignature contextSignature,
            List<BuildFileContent> snapshotFiles,
            Path optionalLocalRepoDir,
            List<ValidationStage> stages,
            ValidationResourceLimits limits,
            java.util.function.Consumer<String> onContainerStarted,
            java.util.function.Consumer<String> onContainerFinished
    ) {
        String containerName = "upgradeguard-val-"
                + snapshotKind.name().toLowerCase()
                + "-"
                + UUID.randomUUID().toString().substring(0, 8);

        if (!commandExecutor.isDockerAvailable()) {
            return new ValidationEvidence(
                    snapshotKind,
                    contextSignature.contextId(),
                    containerName,
                    ValidationResultStatus.INFRASTRUCTURE_FAILED,
                    null,
                    null,
                    0L,
                    "",
                    "",
                    "Docker daemon is unavailable; cannot run isolated Maven validation.",
                    true
            );
        }

        Path snapshotDir = null;
        Path workDir = null;
        boolean containerCleaned = true;

        try {
            snapshotDir = Files.createTempDirectory("upgradeguard-snapshot-" + snapshotKind.name().toLowerCase() + "-");
            workDir = Files.createTempDirectory("upgradeguard-work-" + snapshotKind.name().toLowerCase() + "-");
            stageFiles(snapshotFiles, snapshotDir);

            List<String> command;
            try {
                command = commandBuilder.buildCommand(
                        containerName,
                        contextSignature.jdkVersion(),
                        snapshotDir,
                        workDir,
                        optionalLocalRepoDir,
                        contextSignature.activeProfiles(),
                        contextSignature.inactiveProfiles(),
                        contextSignature.userProperties(),
                        stages,
                        limits
                );
            } catch (IllegalArgumentException e) {
                return new ValidationEvidence(
                        snapshotKind,
                        contextSignature.contextId(),
                        containerName,
                        ValidationResultStatus.INFRASTRUCTURE_FAILED,
                        null,
                        null,
                        0L,
                        "",
                        "",
                        DependencyContextGraphApiService.sanitize(e.getMessage()),
                        true
                );
            }

            if (optionalLocalRepoDir != null) {
                // Re-verify immediately before container launch to narrow the TOCTOU window (UG-SEC-002).
                if (Files.isSymbolicLink(optionalLocalRepoDir)
                        || !Files.isDirectory(optionalLocalRepoDir, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        || !optionalLocalRepoDir.toRealPath().equals(optionalLocalRepoDir.toAbsolutePath().normalize())) {
                    return new ValidationEvidence(
                            snapshotKind,
                            contextSignature.contextId(),
                            containerName,
                            ValidationResultStatus.INFRASTRUCTURE_FAILED,
                            null,
                            null,
                            0L,
                            "",
                            "",
                            "Refusing mount: managed repository path changed or became a symbolic link.",
                            true
                    );
                }
            }

            if (onContainerStarted != null) {
                onContainerStarted.accept(containerName);
            }
            ContainerCommandExecutor.ExecutionOutcome outcome;
            try {
                outcome = commandExecutor.execute(containerName, command, limits.timeoutSeconds());
            } finally {
                if (onContainerFinished != null) {
                    onContainerFinished.accept(containerName);
                }
            }

            if (outcome.timedOut() || outcome.cancelled() || outcome.startupFailed()) {
                containerCleaned = commandExecutor.forceRemoveContainer(containerName);
            }

            ValidationResultClassifier.Classification classification =
                    resultClassifier.classify(outcome, stages);

            String commandSummary = DependencyContextGraphApiService.sanitize(String.join(" ", command));

            return new ValidationEvidence(
                    snapshotKind,
                    contextSignature.contextId(),
                    containerName,
                    classification.status(),
                    outcome.exitCode(),
                    classification.failedStage(),
                    outcome.durationMs(),
                    commandSummary,
                    DependencyContextGraphApiService.sanitize(outcome.output()),
                    DependencyContextGraphApiService.sanitize(classification.errorSummary()),
                    containerCleaned
            );
        } catch (IOException e) {
            return new ValidationEvidence(
                    snapshotKind,
                    contextSignature.contextId(),
                    containerName,
                    ValidationResultStatus.INFRASTRUCTURE_FAILED,
                    null,
                    null,
                    0L,
                    "",
                    "",
                    DependencyContextGraphApiService.sanitize("Failed to prepare isolated snapshot: " + e.getMessage()),
                    containerCleaned
            );
        } finally {
            deleteQuietly(snapshotDir);
            deleteQuietly(workDir);
        }
    }

    public boolean cancelContainer(String containerName) {
        return commandExecutor.forceRemoveContainer(containerName);
    }

    private void stageFiles(List<BuildFileContent> files, Path targetDir) throws IOException {
        for (BuildFileContent file : files) {
            if (file.buildTool() != BuildTool.MAVEN) {
                continue;
            }
            String rawPath = file.filePath();
            if (rawPath == null || rawPath.isBlank() || rawPath.indexOf('\0') >= 0) {
                throw new IOException("Refusing invalid snapshot path: " + rawPath);
            }
            Path rel = Path.of(rawPath).normalize();
            if (rel.isAbsolute() || rel.startsWith("..")) {
                throw new IOException("Refusing unsafe snapshot path: " + rawPath);
            }
            Path destination = targetDir.resolve(rel).normalize();
            if (!destination.startsWith(targetDir)) {
                throw new IOException("Refusing path traversal outside snapshot dir: " + rawPath);
            }
            if (Files.isSymbolicLink(destination) || (destination.getParent() != null && Files.isSymbolicLink(destination.getParent()))) {
                throw new IOException("Refusing symbolic link in snapshot dir: " + rawPath);
            }
            Files.createDirectories(destination.getParent());
            Files.writeString(destination, file.content());
        }
    }

    private void deleteQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp directory.
                }
            }
        } catch (IOException ignored) {
            // Best-effort cleanup.
        }
    }
}
