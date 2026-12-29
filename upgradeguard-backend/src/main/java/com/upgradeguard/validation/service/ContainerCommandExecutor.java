package com.upgradeguard.validation.service;

import java.util.List;

/**
 * Abstraction over container execution so validation orchestration and classification
 * are fully unit-testable without requiring a live Docker daemon.
 */
public interface ContainerCommandExecutor {

    boolean isDockerAvailable();

    ExecutionOutcome execute(
            String containerName,
            List<String> command,
            long timeoutSeconds
    );

    boolean forceRemoveContainer(String containerName);

    record ExecutionOutcome(
            Integer exitCode,
            String output,
            long durationMs,
            boolean timedOut,
            boolean cancelled,
            boolean startupFailed,
            String errorMessage
    ) {
    }
}
