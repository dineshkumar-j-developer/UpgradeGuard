package com.upgradeguard.analysis.job;

/**
 * Callback interface allowing {@link com.upgradeguard.analysis.service.AnalysisOrchestrationService}
 * to report real stage transitions, maintain worker heartbeats, and honor cooperative cancellation.
 */
public interface AnalysisProgressListener {

    AnalysisProgressListener NO_OP = (stage, percent) -> {};

    void onStage(String stage, int progressPercent);

    default boolean isCancellationRequested() {
        return false;
    }

    default void onContainerStarted(String containerName) {
    }

    default void onContainerFinished(String containerName) {
    }
}
