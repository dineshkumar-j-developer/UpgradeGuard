package com.upgradeguard.impact.risk.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.validation.dto.ValidationStage;

import java.util.List;

public record UpgradeRiskAssessment(
        ProjectInfoResponse project,
        RiskCategory riskCategory,
        Integer score,
        ConfidenceLevel confidence,
        int totalContexts,
        int validatedContexts,
        int unverifiedContexts,
        int highOrCriticalContexts,
        List<RiskScoreFactor> contributingFactors,
        List<String> positiveEvidence,
        List<String> negativeEvidence,
        List<String> unverifiedAreas,
        List<ValidationStage> failedStages,
        List<ContextRiskAssessment> contextAssessments,
        List<DiagnosticResponse> diagnostics,
        String explanation,
        String compatibilityNote
) {
    public static final String DEFAULT_COMPATIBILITY_NOTE =
            "Evidence-based risk assessment summarizes available graph comparison, impact signature, "
                    + "and isolated validation evidence only. A LOW score does NOT guarantee runtime compatibility.";

    public UpgradeRiskAssessment {
        contributingFactors = contributingFactors == null ? List.of() : List.copyOf(contributingFactors);
        positiveEvidence = positiveEvidence == null ? List.of() : List.copyOf(positiveEvidence);
        negativeEvidence = negativeEvidence == null ? List.of() : List.copyOf(negativeEvidence);
        unverifiedAreas = unverifiedAreas == null ? List.of() : List.copyOf(unverifiedAreas);
        failedStages = failedStages == null ? List.of() : List.copyOf(failedStages);
        contextAssessments = contextAssessments == null ? List.of() : List.copyOf(contextAssessments);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (compatibilityNote == null || compatibilityNote.isBlank()) {
            compatibilityNote = DEFAULT_COMPATIBILITY_NOTE;
        }
    }
}
