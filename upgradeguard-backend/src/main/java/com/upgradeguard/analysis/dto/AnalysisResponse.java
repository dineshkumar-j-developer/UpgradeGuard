package com.upgradeguard.analysis.dto;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.reduction.dto.ContextReductionResponse;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.impact.signature.dto.ImpactSignatureResponse;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.validation.dto.ValidationResponse;

import java.util.List;

public record AnalysisResponse(
        String analysisId,
        AnalysisOverallStatus overallStatus,
        ProjectInfoResponse project,
        List<AppliedUpgradeResponse> upgrades,
        BuildContextSummaryResponse contextSummary,
        GraphComparisonResponse graphComparison,
        ImpactSignatureResponse impactSignatures,
        ContextReductionResponse contextReduction,
        ValidationResponse validation,
        UpgradeRiskAssessment riskAssessment,
        List<String> positiveEvidence,
        List<String> negativeEvidence,
        List<String> unverifiedAreas,
        List<StageExecutionRecord> stageExecutions,
        List<DiagnosticResponse> diagnostics,
        String compatibilityNote,
        ApiCompatibilityAnalysisResult apiCompatibility
) {
    public static final String DEFAULT_COMPATIBILITY_NOTE =
            "UpgradeGuard combines dependency-graph analysis, impact signatures, context reduction, "
                    + "structural API compatibility analysis, and isolated Maven build validation. "
                    + "Successful analysis does NOT guarantee runtime compatibility.";

    public AnalysisResponse(
            String analysisId,
            AnalysisOverallStatus overallStatus,
            ProjectInfoResponse project,
            List<AppliedUpgradeResponse> upgrades,
            BuildContextSummaryResponse contextSummary,
            GraphComparisonResponse graphComparison,
            ImpactSignatureResponse impactSignatures,
            ContextReductionResponse contextReduction,
            ValidationResponse validation,
            UpgradeRiskAssessment riskAssessment,
            List<String> positiveEvidence,
            List<String> negativeEvidence,
            List<String> unverifiedAreas,
            List<StageExecutionRecord> stageExecutions,
            List<DiagnosticResponse> diagnostics,
            String compatibilityNote
    ) {
        this(
                analysisId, overallStatus, project, upgrades, contextSummary,
                graphComparison, impactSignatures, contextReduction, validation,
                riskAssessment, positiveEvidence, negativeEvidence, unverifiedAreas,
                stageExecutions, diagnostics, compatibilityNote, null
        );
    }

    public AnalysisResponse {
        upgrades = upgrades == null ? List.of() : List.copyOf(upgrades);
        positiveEvidence = positiveEvidence == null ? List.of() : List.copyOf(positiveEvidence);
        negativeEvidence = negativeEvidence == null ? List.of() : List.copyOf(negativeEvidence);
        unverifiedAreas = unverifiedAreas == null ? List.of() : List.copyOf(unverifiedAreas);
        stageExecutions = stageExecutions == null ? List.of() : List.copyOf(stageExecutions);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        if (compatibilityNote == null || compatibilityNote.isBlank()) {
            compatibilityNote = DEFAULT_COMPATIBILITY_NOTE;
        }
    }
}
