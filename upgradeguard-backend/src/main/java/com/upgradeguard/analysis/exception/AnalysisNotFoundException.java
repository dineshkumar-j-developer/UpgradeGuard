package com.upgradeguard.analysis.exception;

public class AnalysisNotFoundException extends RuntimeException {
    public AnalysisNotFoundException(String analysisId) {
        super("Analysis run not found: " + analysisId);
    }
}
