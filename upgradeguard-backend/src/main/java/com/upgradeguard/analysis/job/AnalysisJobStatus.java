package com.upgradeguard.analysis.job;

public enum AnalysisJobStatus {
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCEL_REQUESTED,
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }

    public boolean canTransitionTo(AnalysisJobStatus target) {
        if (target == null || target == this) {
            return target == this;
        }
        return switch (this) {
            case QUEUED -> target == RUNNING || target == CANCELLED || target == FAILED;
            case RUNNING -> target == COMPLETED || target == FAILED || target == CANCEL_REQUESTED || target == CANCELLED || target == QUEUED;
            case CANCEL_REQUESTED -> target == CANCELLED || target == FAILED || target == COMPLETED;
            case COMPLETED, FAILED, CANCELLED -> false;
        };
    }
}
