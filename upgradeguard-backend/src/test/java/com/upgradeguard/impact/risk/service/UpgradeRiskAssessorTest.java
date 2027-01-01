package com.upgradeguard.impact.risk.service;

import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.dto.GraphComparisonSummaryResponse;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import com.upgradeguard.impact.risk.dto.RiskCategory;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import com.upgradeguard.impact.signature.dto.ImpactSignatureResponse;
import com.upgradeguard.impact.signature.dto.ImpactSignatureSummaryResponse;
import com.upgradeguard.validation.dto.ContextValidationTrace;
import com.upgradeguard.validation.dto.RepresentativeValidationResult;
import com.upgradeguard.validation.dto.SnapshotKind;
import com.upgradeguard.validation.dto.ValidationEvidence;
import com.upgradeguard.validation.dto.ValidationResponse;
import com.upgradeguard.validation.dto.ValidationResultStatus;
import com.upgradeguard.validation.dto.ValidationStage;
import com.upgradeguard.validation.dto.ValidationSummaryResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpgradeRiskAssessorTest {

    private final UpgradeRiskAssessor assessor = new UpgradeRiskAssessor();

    @Test
    void shouldAssessNoChangeValidatedUpgradeAsLowWithHighConfidence() {
        GraphComparisonResponse cmp = comparison(List.of(context("ctx-1", "FULL", false, List.of())));
        ImpactSignatureResponse sig = signatures(List.of(sig("ctx-1", "FULL", "h1")));
        ValidationResponse val = validation("ctx-1", ValidationResultStatus.PASSED, ValidationResultStatus.PASSED, null, "PASSED");

        UpgradeRiskAssessment result = assessor.assess(cmp, sig, val);

        assertEquals(RiskCategory.LOW, result.riskCategory());
        assertEquals(0, result.score());
        assertEquals(ConfidenceLevel.HIGH, result.confidence());
        assertTrue(result.positiveEvidence().stream().anyMatch(e -> e.contains("passed")));
    }

    @Test
    void shouldAssessVersionChangeValidatedUpgradeAsLowAndMultipleChangesHigher() {
        DependencyChangeResponse verChange = change(DependencyChangeType.VERSION_CHANGED, "com.a:lib:jar");
        GraphComparisonResponse lowCmp = comparison(List.of(context("ctx-1", "FULL", true, List.of(verChange))));
        ValidationResponse passVal = validation("ctx-1", ValidationResultStatus.PASSED, ValidationResultStatus.PASSED, null, "PASSED");

        UpgradeRiskAssessment low = assessor.assess(lowCmp, signatures(List.of(sig("ctx-1", "FULL", "h1"))), passVal);
        assertEquals(RiskCategory.LOW, low.riskCategory());
        assertEquals(5, low.score());
        assertEquals(ConfidenceLevel.HIGH, low.confidence());

        List<DependencyChangeResponse> many = List.of(
                change(DependencyChangeType.VERSION_CHANGED, "com.a:l1:jar"),
                change(DependencyChangeType.REMOVED, "com.a:l2:jar"),
                change(DependencyChangeType.SCOPE_CHANGED, "com.a:l3:jar"),
                change(DependencyChangeType.ADDED, "com.a:l4:jar")
        );
        UpgradeRiskAssessment multi = assessor.assess(
                comparison(List.of(context("ctx-1", "FULL", true, many))),
                signatures(List.of(sig("ctx-1", "FULL", "h2"))),
                passVal
        );
        assertEquals(RiskCategory.MEDIUM, multi.riskCategory());
        assertEquals(25, multi.score()); // 5 + 10 + 6 + 4
    }

    @Test
    void shouldAssessNewlyUnresolvedDependencyAndCompilationAndTestFailures() {
        DependencyChangeResponse unres = change(DependencyChangeType.NEWLY_UNRESOLVED, "com.a:missing:jar");
        UpgradeRiskAssessment unresResult = assessor.assess(
                comparison(List.of(context("ctx-1", "PARTIAL", true, List.of(unres)))),
                signatures(List.of(sig("ctx-1", "PARTIAL", "h-u"))),
                null
        );
        assertEquals(RiskCategory.HIGH, unresResult.riskCategory());
        assertTrue(unresResult.negativeEvidence().stream().anyMatch(e -> e.contains("unresolved")));

        UpgradeRiskAssessment compileFail = assessor.assess(
                comparison(List.of(context("ctx-1", "FULL", true, List.of(change(DependencyChangeType.VERSION_CHANGED, "com.a:lib:jar"))))),
                signatures(List.of(sig("ctx-1", "FULL", "h-c"))),
                validation("ctx-1", ValidationResultStatus.PASSED, ValidationResultStatus.COMPILATION_FAILED, ValidationStage.COMPILE, "REGRESSION_DETECTED")
        );
        assertEquals(RiskCategory.CRITICAL, compileFail.riskCategory());
        assertTrue(compileFail.failedStages().contains(ValidationStage.COMPILE));

        UpgradeRiskAssessment testFail = assessor.assess(
                comparison(List.of(context("ctx-1", "FULL", true, List.of(change(DependencyChangeType.VERSION_CHANGED, "com.a:lib:jar"))))),
                signatures(List.of(sig("ctx-1", "FULL", "h-t"))),
                validation("ctx-1", ValidationResultStatus.PASSED, ValidationResultStatus.TEST_FAILED, ValidationStage.TEST, "REGRESSION_DETECTED")
        );
        assertEquals(RiskCategory.HIGH, testFail.riskCategory());
        assertTrue(testFail.failedStages().contains(ValidationStage.TEST));
    }

    @Test
    void shouldReturnInsufficientEvidenceForInfraFailureTimeoutAndUnavailableComparison() {
        DependencyChangeResponse ch = change(DependencyChangeType.VERSION_CHANGED, "com.a:lib:jar");
        GraphComparisonResponse cmp = comparison(List.of(context("ctx-1", "FULL", true, List.of(ch))));
        ImpactSignatureResponse sig = signatures(List.of(sig("ctx-1", "FULL", "h1")));

        UpgradeRiskAssessment infra = assessor.assess(
                cmp, sig,
                validation("ctx-1", ValidationResultStatus.INFRASTRUCTURE_FAILED, ValidationResultStatus.INFRASTRUCTURE_FAILED, null, "INCONCLUSIVE")
        );
        assertEquals(RiskCategory.INSUFFICIENT_EVIDENCE, infra.riskCategory());
        assertNull(infra.score());
        assertTrue(infra.unverifiedAreas().stream().anyMatch(u -> u.contains("INFRASTRUCTURE_FAILED")));

        UpgradeRiskAssessment timeout = assessor.assess(
                cmp, sig,
                validation("ctx-1", ValidationResultStatus.PASSED, ValidationResultStatus.TIMED_OUT, null, "INCONCLUSIVE")
        );
        assertEquals(RiskCategory.INSUFFICIENT_EVIDENCE, timeout.riskCategory());
        assertNull(timeout.score());
        assertTrue(timeout.unverifiedAreas().stream().anyMatch(u -> u.contains("TIMED_OUT")));

        UpgradeRiskAssessment unavail = assessor.assess(
                comparison(List.of(context("ctx-1", "UNAVAILABLE", false, List.of()))),
                signatures(List.of(sig("ctx-1", "UNAVAILABLE", "h-un"))),
                null
        );
        assertEquals(RiskCategory.INSUFFICIENT_EVIDENCE, unavail.riskCategory());
        assertEquals(ConfidenceLevel.UNKNOWN, unavail.confidence());
    }

    @Test
    void shouldNotHideHighRiskContextInProjectAggregationAndBeDeterministic() {
        DependencyChangeResponse ch = change(DependencyChangeType.VERSION_CHANGED, "com.a:lib:jar");
        ContextComparisonResponse c1 = context("ctx-1", "FULL", true, List.of(ch));
        ContextComparisonResponse c2 = context("ctx-2", "FULL", true, List.of(ch));

        ValidationResponse val = new ValidationResponse(
                null, "COMPLETED",
                new ValidationSummaryResponse(2, 2, 1, 1, 0, 0, 0, 0, 0),
                List.of(
                        rep("ctx-1", ValidationResultStatus.PASSED, ValidationResultStatus.PASSED, null, "PASSED"),
                        rep("ctx-2", ValidationResultStatus.PASSED, ValidationResultStatus.COMPILATION_FAILED, ValidationStage.COMPILE, "REGRESSION_DETECTED")
                ),
                List.of(
                        new ContextValidationTrace("ctx-1", "grp-1", "ctx-1", "FULL", "PASSED", ValidationResultStatus.PASSED, ValidationResultStatus.PASSED),
                        new ContextValidationTrace("ctx-2", "grp-2", "ctx-2", "FULL", "REGRESSION_DETECTED", ValidationResultStatus.PASSED, ValidationResultStatus.COMPILATION_FAILED)
                ),
                List.of(), null
        );

        UpgradeRiskAssessment a = assessor.assess(
                comparison(List.of(c1, c2)),
                signatures(List.of(sig("ctx-1", "FULL", "h1"), sig("ctx-2", "FULL", "h2"))),
                val
        );
        UpgradeRiskAssessment b = assessor.assess(
                comparison(List.of(c2, c1)),
                signatures(List.of(sig("ctx-2", "FULL", "h2"), sig("ctx-1", "FULL", "h1"))),
                val
        );

        assertEquals(RiskCategory.CRITICAL, a.riskCategory());
        assertEquals(1, a.highOrCriticalContexts());
        assertEquals(a.score(), b.score());
        assertEquals(a.explanation(), b.explanation());
    }

    @Test
    void shouldIncorporateApiCompatibilityFindingsWithoutInflatingUnresolvedOrInsufficient() {
        GraphComparisonResponse cmp = comparison(List.of(context("ctx-1", "FULL", true,
                List.of(change(DependencyChangeType.VERSION_CHANGED, "com.a:lib:jar")))));
        ImpactSignatureResponse sig = signatures(List.of(sig("ctx-1", "FULL", "h1")));
        ValidationResponse passVal = validation("ctx-1", ValidationResultStatus.PASSED, ValidationResultStatus.PASSED, null, "PASSED");

        com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult confirmedBreak =
                new com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult(
                        "COMPLETED", 1, 1, List.of(), 1, 0, 2, 0, 0, List.of()
                );
        UpgradeRiskAssessment breakRisk = assessor.assess(cmp, sig, passVal, confirmedBreak);
        assertEquals(RiskCategory.HIGH, breakRisk.riskCategory());
        assertEquals(35, breakRisk.score()); // 5 (version) + 30 (confirmed break)
        assertTrue(breakRisk.contributingFactors().stream().anyMatch(f -> "API_CONFIRMED_BREAKING_CHANGE".equals(f.factor())));
        assertTrue(breakRisk.explanation().contains("confirmedBreaking=1"));

        com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult unresolvedOnly =
                new com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult(
                        "PARTIAL", 1, 1, List.of(), 0, 0, 0, 5, 1, List.of()
                );
        UpgradeRiskAssessment unresolvedRisk = assessor.assess(cmp, sig, passVal, unresolvedOnly);
        assertEquals(RiskCategory.LOW, unresolvedRisk.riskCategory());
        assertEquals(5, unresolvedRisk.score()); // unresolved & insufficient add 0 points
        assertEquals(ConfidenceLevel.MEDIUM, unresolvedRisk.confidence()); // downgraded due to insufficient metadata
        assertTrue(unresolvedRisk.unverifiedAreas().stream().anyMatch(u -> u.contains("unresolved")));
        assertTrue(unresolvedRisk.unverifiedAreas().stream().anyMatch(u -> u.contains("insufficient")));
    }

    private DependencyChangeResponse change(DependencyChangeType type, String key) {
        return new DependencyChangeResponse(type, key, "1.0", "2.0", "compile", "compile", 1, 1, false, false, List.of(), List.of(), null, null, "");
    }

    private ContextComparisonResponse context(String id, String confidence, boolean hasChanges, List<DependencyChangeResponse> changes) {
        ModuleComparisonResponse mod = new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "COMPLETE", confidence, hasChanges, changes, List.of()
        );
        return new ContextComparisonResponse(
                id, "21", null, Map.of(), Set.of(), Set.of(), "COMPLETE", "COMPLETE", confidence, hasChanges, List.of(mod)
        );
    }

    private GraphComparisonResponse comparison(List<ContextComparisonResponse> contexts) {
        return new GraphComparisonResponse(
                new ProjectInfoResponse(null, null), "SIMULATED",
                new GraphComparisonSummaryResponse(contexts.size(), 0, contexts.size(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                List.of(), contexts, List.of(), null
        );
    }

    private ImpactSignature sig(String id, String conf, String hash) {
        return new ImpactSignature(id, "21", null, Map.of(), Set.of(), Set.of(), "SHA-256", hash, conf,
                "COMPLETE", "FULL".equals(conf) ? "COMPLETE" : conf, true, "FULL".equals(conf), List.of(), "c:" + hash);
    }

    private ImpactSignatureResponse signatures(List<ImpactSignature> sigs) {
        return new ImpactSignatureResponse(
                new ProjectInfoResponse(null, null), "SIMULATED",
                new ImpactSignatureSummaryResponse(sigs.size(), 1, 1, 0, 0, 0, 0, 0),
                sigs, List.of(), null
        );
    }

    private RepresentativeValidationResult rep(
            String ctxId, ValidationResultStatus orig, ValidationResultStatus upg, ValidationStage stage, String outcome
    ) {
        return new RepresentativeValidationResult(
                "grp-" + ctxId, ctxId, List.of(ctxId), "h", "FULL",
                new ValidationEvidence(SnapshotKind.ORIGINAL, ctxId, "c-o", orig, orig == ValidationResultStatus.PASSED ? 0 : 1, null, 10, "", "", null, true),
                new ValidationEvidence(SnapshotKind.UPGRADED, ctxId, "c-u", upg, upg == ValidationResultStatus.PASSED ? 0 : 1, stage, 10, "", "", null, true),
                outcome
        );
    }

    private ValidationResponse validation(
            String ctxId, ValidationResultStatus orig, ValidationResultStatus upg, ValidationStage stage, String outcome
    ) {
        return new ValidationResponse(
                null, "COMPLETED",
                new ValidationSummaryResponse(1, 1, 0, 0, 0, 0, 0, 0, 0),
                List.of(rep(ctxId, orig, upg, stage, outcome)),
                List.of(new ContextValidationTrace(ctxId, "grp-1", ctxId, "FULL", outcome, orig, upg)),
                List.of(), null
        );
    }
}
