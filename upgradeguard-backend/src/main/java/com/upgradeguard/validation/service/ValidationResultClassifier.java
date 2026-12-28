package com.upgradeguard.validation.service;

import com.upgradeguard.validation.dto.ValidationResultStatus;
import com.upgradeguard.validation.dto.ValidationStage;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Classifies container/Maven execution outcomes into explicit {@link ValidationResultStatus}
 * values without conflating infrastructure failures or timeouts with dependency incompatibility.
 */
@Component
public class ValidationResultClassifier {

    public Classification classify(
            ContainerCommandExecutor.ExecutionOutcome outcome,
            List<ValidationStage> requestedStages
    ) {
        if (outcome == null) {
            return new Classification(
                    ValidationResultStatus.INFRASTRUCTURE_FAILED,
                    null,
                    "No execution outcome was returned by the container runner."
            );
        }
        if (outcome.cancelled()) {
            return new Classification(
                    ValidationResultStatus.CANCELLED,
                    null,
                    nonBlankOr(outcome.errorMessage(), "Validation execution was cancelled.")
            );
        }
        if (outcome.timedOut()) {
            return new Classification(
                    ValidationResultStatus.TIMED_OUT,
                    null,
                    nonBlankOr(outcome.errorMessage(), "Validation execution timed out.")
            );
        }
        if (outcome.startupFailed()) {
            return new Classification(
                    ValidationResultStatus.INFRASTRUCTURE_FAILED,
                    null,
                    nonBlankOr(outcome.errorMessage(), "Container startup failed.")
            );
        }
        if (outcome.exitCode() != null && outcome.exitCode() == 0) {
            return new Classification(ValidationResultStatus.PASSED, null, null);
        }

        String lower = outcome.output() == null ? "" : outcome.output().toLowerCase(Locale.ROOT);

        // Detect Docker daemon / image pull / runtime infrastructure errors first.
        if (lower.contains("cannot connect to the docker daemon")
                || lower.contains("failed to connect to the docker api")
                || lower.contains("docker: error response from daemon")
                || lower.contains("unable to find image")
                || lower.contains("pull access denied")) {
            return new Classification(
                    ValidationResultStatus.INFRASTRUCTURE_FAILED,
                    null,
                    extractErrorLine(outcome.output(), "Docker infrastructure failure.")
            );
        }

        // Detect dependency resolution failures.
        if (lower.contains("could not resolve dependencies")
                || lower.contains("could not find artifact")
                || lower.contains("failure to find ")
                || lower.contains("failed to collect dependencies")
                || lower.contains("dependency resolution")) {
            return new Classification(
                    ValidationResultStatus.DEPENDENCY_RESOLUTION_FAILED,
                    ValidationStage.DEPENDENCY_RESOLUTION,
                    extractErrorLine(outcome.output(), "Maven dependency resolution failed.")
            );
        }

        // Detect compilation failures.
        if (lower.contains("compilation failure")
                || lower.contains("compilation error")
                || lower.contains("maven-compiler-plugin")
                || lower.contains("cannot find symbol")) {
            return new Classification(
                    ValidationResultStatus.COMPILATION_FAILED,
                    ValidationStage.COMPILE,
                    extractErrorLine(outcome.output(), "Maven compilation failed.")
            );
        }

        // Detect test failures.
        if (lower.contains("there are test failures")
                || lower.contains("maven-surefire-plugin")
                || lower.contains("tests run:") && (lower.contains("failures:") || lower.contains("errors:"))) {
            return new Classification(
                    ValidationResultStatus.TEST_FAILED,
                    ValidationStage.TEST,
                    extractErrorLine(outcome.output(), "Maven test execution failed.")
            );
        }

        // Unrecognized non-zero exit code is conservatively reported as INFRASTRUCTURE_FAILED
        // rather than falsely claiming dependency incompatibility.
        return new Classification(
                ValidationResultStatus.INFRASTRUCTURE_FAILED,
                null,
                extractErrorLine(
                        outcome.output(),
                        "Container exited with code " + outcome.exitCode() + " without a recognized Maven failure signature."
                )
        );
    }

    private String extractErrorLine(String output, String fallback) {
        if (output == null || output.isBlank()) {
            return fallback;
        }
        String[] lines = output.split("\\R");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("[ERROR]") && trimmed.length() > 8) {
                return trimmed;
            }
        }
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed.length() > 300 ? trimmed.substring(0, 300) : trimmed;
            }
        }
        return fallback;
    }

    private String nonBlankOr(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }

    public record Classification(
            ValidationResultStatus status,
            ValidationStage failedStage,
            String errorSummary
    ) {
    }
}
