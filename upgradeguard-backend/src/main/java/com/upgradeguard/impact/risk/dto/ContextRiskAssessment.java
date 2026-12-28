package com.upgradeguard.impact.risk.dto;

import com.upgradeguard.validation.dto.ValidationResultStatus;
import com.upgradeguard.validation.dto.ValidationStage;

import java.util.List;

public record ContextRiskAssessment(
        String contextId,
        String representativeContextId,
        RiskCategory riskCategory,
        Integer score,
        ConfidenceLevel confidence,
        String comparisonConfidence,
        String signatureHash,
        ValidationResultStatus originalValidationStatus,
        ValidationResultStatus upgradedValidationStatus,
        String validationOutcome,
        List<RiskScoreFactor> factors,
        List<String> positiveEvidence,
        List<String> negativeEvidence,
        List<String> unverifiedAreas,
        List<ValidationStage> failedStages,
        List<ModuleRiskAssessment> moduleAssessments,
        String explanation
) {
    public ContextRiskAssessment {
        factors = factors == null ? List.of() : List.copyOf(factors);
        positiveEvidence = positiveEvidence == null ? List.of() : List.copyOf(positiveEvidence);
        negativeEvidence = negativeEvidence == null ? List.of() : List.copyOf(negativeEvidence);
        unverifiedAreas = unverifiedAreas == null ? List.of() : List.copyOf(unverifiedAreas);
        failedStages = failedStages == null ? List.of() : List.copyOf(failedStages);
        moduleAssessments = moduleAssessments == null ? List.of() : List.copyOf(moduleAssessments);
    }
}
