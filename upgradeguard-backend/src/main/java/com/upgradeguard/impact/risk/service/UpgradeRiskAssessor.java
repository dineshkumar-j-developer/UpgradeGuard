package com.upgradeguard.impact.risk.service;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import com.upgradeguard.impact.risk.dto.ContextRiskAssessment;
import com.upgradeguard.impact.risk.dto.ModuleRiskAssessment;
import com.upgradeguard.impact.risk.dto.RiskCategory;
import com.upgradeguard.impact.risk.dto.RiskScoreFactor;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import com.upgradeguard.impact.signature.dto.ImpactSignatureResponse;
import com.upgradeguard.impact.signature.dto.ModuleImpactSignature;
import com.upgradeguard.validation.dto.ContextValidationTrace;
import com.upgradeguard.validation.dto.RepresentativeValidationResult;
import com.upgradeguard.validation.dto.ValidationResponse;
import com.upgradeguard.validation.dto.ValidationResultStatus;
import com.upgradeguard.validation.dto.ValidationStage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Computes transparent, deterministic, evidence-based upgrade risk assessments from
 * graph comparison, impact signature, and isolated Docker validation evidence.
 */
@Component
public class UpgradeRiskAssessor {

    // Transparent per-change structural weights and caps (total normalized to 0..100).
    static final int W_VERSION = 5, CAP_VERSION = 20;
    static final int W_ADDED = 4, CAP_ADDED = 16;
    static final int W_REMOVED = 10, CAP_REMOVED = 30;
    static final int W_SCOPE = 6, CAP_SCOPE = 18;
    static final int W_RELATIONSHIP = 3, CAP_RELATIONSHIP = 12;
    static final int W_EXCLUSION = 4, CAP_EXCLUSION = 12;
    static final int W_NEWLY_UNRESOLVED = 25, CAP_NEWLY_UNRESOLVED = 50;

    // Validation regression weights (only when original PASSED and upgraded failed with a Maven error).
    static final int W_DEP_RES_FAILURE = 55;
    static final int W_COMPILE_FAILURE = 65;
    static final int W_TEST_FAILURE = 50;

    // API compatibility weights (explainable, deterministic; UNRESOLVED/INSUFFICIENT add 0 points).
    static final int W_API_CONFIRMED_BREAKING = 30, CAP_API_CONFIRMED_BREAKING = 60;
    static final int W_API_POTENTIAL_BREAKING = 12, CAP_API_POTENTIAL_BREAKING = 24;

    public UpgradeRiskAssessment assess(
            GraphComparisonResponse comparison,
            ImpactSignatureResponse signatureResponse,
            ValidationResponse validationResponse
    ) {
        return assess(comparison, signatureResponse, validationResponse, null);
    }

    public UpgradeRiskAssessment assess(
            GraphComparisonResponse comparison,
            ImpactSignatureResponse signatureResponse,
            ValidationResponse validationResponse,
            ApiCompatibilityAnalysisResult apiResult
    ) {
        if (comparison == null) {
            throw new IllegalArgumentException("Graph comparison response is required.");
        }

        Map<String, ImpactSignature> signatureByContextId = new LinkedHashMap<>();
        if (signatureResponse != null) {
            for (ImpactSignature sig : signatureResponse.signatures()) {
                signatureByContextId.put(sig.contextId(), sig);
            }
        }

        Map<String, ContextValidationTrace> traceByContextId = new LinkedHashMap<>();
        Map<String, RepresentativeValidationResult> repById = new LinkedHashMap<>();
        if (validationResponse != null) {
            for (ContextValidationTrace trace : validationResponse.contextTraces()) {
                traceByContextId.put(trace.originalContextId(), trace);
            }
            for (RepresentativeValidationResult rep : validationResponse.representatives()) {
                repById.put(rep.representativeContextId(), rep);
            }
        }

        List<ContextRiskAssessment> contextAssessments = new ArrayList<>();
        List<ContextComparisonResponse> sortedContexts = new ArrayList<>(comparison.contexts());
        sortedContexts.sort(Comparator.comparing(c -> Objects.toString(c.contextId(), "")));

        for (ContextComparisonResponse ctx : sortedContexts) {
            ImpactSignature sig = signatureByContextId.get(ctx.contextId());
            ContextValidationTrace trace = traceByContextId.get(ctx.contextId());
            RepresentativeValidationResult rep = trace == null ? null : repById.get(trace.representativeContextId());
            contextAssessments.add(assessContext(ctx, sig, trace, rep));
        }

        List<DiagnosticResponse> diagnostics = new ArrayList<>(comparison.diagnostics());
        if (validationResponse != null) {
            diagnostics.addAll(validationResponse.diagnostics());
        }
        if (apiResult != null) {
            diagnostics.addAll(apiResult.diagnostics());
        }

        return aggregateProject(comparison, contextAssessments, diagnostics, apiResult);
    }

    private ContextRiskAssessment assessContext(
            ContextComparisonResponse ctx,
            ImpactSignature signature,
            ContextValidationTrace trace,
            RepresentativeValidationResult rep
    ) {
        List<RiskScoreFactor> factors = new ArrayList<>();
        List<String> positive = new ArrayList<>();
        List<String> negative = new ArrayList<>();
        List<String> unverified = new ArrayList<>();
        Set<ValidationStage> failedStages = new LinkedHashSet<>();

        String compConfidence = signature != null ? signature.confidence() : ctx.comparisonConfidence();
        String signatureHash = signature == null ? null : signature.signatureHash();

        Map<String, ModuleImpactSignature> modSigByFile = new LinkedHashMap<>();
        if (signature != null) {
            for (ModuleImpactSignature ms : signature.moduleSignatures()) {
                modSigByFile.put(ms.sourceFile(), ms);
            }
        }

        List<ModuleRiskAssessment> moduleAssessments = new ArrayList<>();
        List<ModuleComparisonResponse> sortedModules = new ArrayList<>(ctx.moduleComparisons());
        sortedModules.sort(Comparator.comparing(m -> Objects.toString(m.sourceFile(), "")));

        EnumMap<DependencyChangeType, Integer> totalCounts = new EnumMap<>(DependencyChangeType.class);

        for (ModuleComparisonResponse mod : sortedModules) {
            ModuleImpactSignature modSig = modSigByFile.get(mod.sourceFile());
            EnumMap<DependencyChangeType, Integer> modCounts = countByType(mod.changes());
            modCounts.forEach((k, v) -> totalCounts.merge(k, v, Integer::sum));
            moduleAssessments.add(assessModule(mod, modSig, modCounts));
        }

        int structuralScore = appendStructuralFactors(totalCounts, factors, positive, negative, unverified);

        boolean hasValidation = trace != null && rep != null;
        ValidationResultStatus origStatus = hasValidation ? trace.originalStatus() : null;
        ValidationResultStatus upgStatus = hasValidation ? trace.upgradedStatus() : null;
        String valOutcome = hasValidation ? trace.overallOutcome() : "MISSING";

        int validationScore = 0;
        boolean confirmedRegression = false;
        boolean validationConclusivePass = false;
        boolean validationInconclusiveOrMissing = false;

        if (!hasValidation) {
            validationInconclusiveOrMissing = true;
            unverified.add("Isolated Maven validation was not executed for context " + ctx.contextId() + ".");
        } else if (origStatus == ValidationResultStatus.PASSED && upgStatus == ValidationResultStatus.PASSED) {
            validationConclusivePass = true;
            positive.add("Both ORIGINAL and UPGRADED snapshots passed isolated Maven validation (via representative "
                    + trace.representativeContextId() + ").");
        } else if (origStatus == ValidationResultStatus.PASSED && isMavenFailure(upgStatus)) {
            confirmedRegression = true;
            ValidationStage failedStage = rep.upgraded().failedStage();
            if (failedStage != null) {
                failedStages.add(failedStage);
            }
            int weight = validationFailureWeight(upgStatus);
            validationScore += weight;
            String desc = "Upgraded snapshot failed with " + upgStatus
                    + (failedStage != null ? " at stage " + failedStage : "")
                    + " while original snapshot PASSED.";
            factors.add(new RiskScoreFactor("VALIDATION_" + upgStatus.name(), 1, weight, weight, weight, desc));
            negative.add(desc);
        } else if (isNonConclusive(origStatus) || isNonConclusive(upgStatus)) {
            validationInconclusiveOrMissing = true;
            if (upgStatus == ValidationResultStatus.TIMED_OUT || origStatus == ValidationResultStatus.TIMED_OUT) {
                unverified.add("Validation TIMED_OUT; timeout is NOT classified as dependency incompatibility.");
            }
            if (upgStatus == ValidationResultStatus.INFRASTRUCTURE_FAILED
                    || origStatus == ValidationResultStatus.INFRASTRUCTURE_FAILED) {
                unverified.add("Docker INFRASTRUCTURE_FAILED; infrastructure error is NOT classified as dependency incompatibility.");
            }
            if (upgStatus == ValidationResultStatus.CANCELLED || origStatus == ValidationResultStatus.CANCELLED) {
                unverified.add("Validation was CANCELLED before completion.");
            }
        } else {
            validationInconclusiveOrMissing = true;
            unverified.add("Original snapshot failed baseline validation (" + origStatus + "); outcome is PRE_EXISTING_FAILURE.");
        }

        if ("PARTIAL".equals(compConfidence)) {
            unverified.add("Graph comparison confidence is PARTIAL; some dependencies could not be verified.");
        } else if ("UNAVAILABLE".equals(compConfidence)) {
            unverified.add("Graph comparison confidence is UNAVAILABLE due to a FAILED dependency graph.");
        }

        boolean noStructuralChanges = totalCounts.isEmpty() && !ctx.hasChanges();
        int rawScore = Math.min(100, structuralScore + validationScore);

        RiskCategory category;
        Integer finalScore;

        if (confirmedRegression) {
            finalScore = rawScore;
            if (upgStatus == ValidationResultStatus.COMPILATION_FAILED) {
                category = RiskCategory.CRITICAL;
            } else {
                category = scoreToCategory(rawScore);
                if (category == RiskCategory.LOW || category == RiskCategory.MEDIUM) {
                    category = RiskCategory.HIGH;
                }
            }
        } else if ("UNAVAILABLE".equals(compConfidence)) {
            category = RiskCategory.INSUFFICIENT_EVIDENCE;
            finalScore = null;
        } else if (validationInconclusiveOrMissing) {
            if (totalCounts.getOrDefault(DependencyChangeType.NEWLY_UNRESOLVED, 0) > 0) {
                finalScore = rawScore;
                category = scoreToCategory(rawScore);
                if (category == RiskCategory.LOW || category == RiskCategory.MEDIUM) {
                    category = RiskCategory.HIGH;
                }
            } else if (noStructuralChanges && "FULL".equals(compConfidence)) {
                finalScore = 0;
                category = RiskCategory.LOW;
            } else {
                category = RiskCategory.INSUFFICIENT_EVIDENCE;
                finalScore = null;
            }
        } else {
            finalScore = rawScore;
            category = scoreToCategory(rawScore);
        }

        ConfidenceLevel confidence = computeConfidence(compConfidence, validationConclusivePass, confirmedRegression);

        String explanation = buildContextExplanation(
                ctx.contextId(),
                category,
                finalScore,
                confidence,
                compConfidence,
                valOutcome,
                negative,
                unverified
        );

        return new ContextRiskAssessment(
                ctx.contextId(),
                trace == null ? null : trace.representativeContextId(),
                category,
                finalScore,
                confidence,
                compConfidence,
                signatureHash,
                origStatus,
                upgStatus,
                valOutcome,
                List.copyOf(factors),
                List.copyOf(positive),
                List.copyOf(negative),
                List.copyOf(unverified),
                List.copyOf(failedStages),
                List.copyOf(moduleAssessments),
                explanation
        );
    }

    private ModuleRiskAssessment assessModule(
            ModuleComparisonResponse mod,
            ModuleImpactSignature modSig,
            EnumMap<DependencyChangeType, Integer> counts
    ) {
        List<RiskScoreFactor> factors = new ArrayList<>();
        List<String> positive = new ArrayList<>();
        List<String> negative = new ArrayList<>();
        List<String> unverified = new ArrayList<>();

        String compConf = modSig != null ? modSig.confidence() : mod.comparisonConfidence();
        int score = appendStructuralFactors(counts, factors, positive, negative, unverified);

        RiskCategory category;
        Integer finalScore;
        if ("UNAVAILABLE".equals(compConf)) {
            category = RiskCategory.INSUFFICIENT_EVIDENCE;
            finalScore = null;
            unverified.add("Module graph comparison is UNAVAILABLE.");
        } else if ("PARTIAL".equals(compConf) && counts.getOrDefault(DependencyChangeType.NEWLY_UNRESOLVED, 0) == 0) {
            category = RiskCategory.INSUFFICIENT_EVIDENCE;
            finalScore = null;
            unverified.add("Module graph comparison is PARTIAL.");
        } else {
            finalScore = Math.min(100, score);
            category = scoreToCategory(finalScore);
        }

        ConfidenceLevel confidence = switch (compConf) {
            case "FULL" -> ConfidenceLevel.HIGH;
            case "PARTIAL" -> ConfidenceLevel.MEDIUM;
            case "UNAVAILABLE" -> ConfidenceLevel.UNKNOWN;
            default -> ConfidenceLevel.UNKNOWN;
        };

        return new ModuleRiskAssessment(
                mod.sourceFile(),
                mod.module(),
                category,
                finalScore,
                confidence,
                compConf,
                modSig == null ? null : modSig.signatureHash(),
                List.copyOf(factors),
                List.copyOf(positive),
                List.copyOf(negative),
                List.copyOf(unverified),
                List.of()
        );
    }

    private int appendStructuralFactors(
            EnumMap<DependencyChangeType, Integer> counts,
            List<RiskScoreFactor> factors,
            List<String> positive,
            List<String> negative,
            List<String> unverified
    ) {
        if (counts.isEmpty()) {
            positive.add("No structural dependency-graph changes detected.");
            return 0;
        }
        int total = 0;
        total += addFactor(counts, DependencyChangeType.VERSION_CHANGED, W_VERSION, CAP_VERSION,
                "Dependency version change(s)", factors, negative);
        total += addFactor(counts, DependencyChangeType.ADDED, W_ADDED, CAP_ADDED,
                "Added dependency/dependencies", factors, negative);
        total += addFactor(counts, DependencyChangeType.REMOVED, W_REMOVED, CAP_REMOVED,
                "Removed dependency/dependencies", factors, negative);
        total += addFactor(counts, DependencyChangeType.SCOPE_CHANGED, W_SCOPE, CAP_SCOPE,
                "Dependency scope change(s)", factors, negative);
        total += addFactor(counts, DependencyChangeType.RELATIONSHIP_CHANGED, W_RELATIONSHIP, CAP_RELATIONSHIP,
                "Dependency relationship/edge change(s)", factors, negative);
        total += addFactor(counts, DependencyChangeType.EXCLUSION_CHANGED, W_EXCLUSION, CAP_EXCLUSION,
                "Dependency exclusion change(s)", factors, negative);
        total += addFactor(counts, DependencyChangeType.NEWLY_UNRESOLVED, W_NEWLY_UNRESOLVED, CAP_NEWLY_UNRESOLVED,
                "Newly unresolved artifact(s)", factors, negative);

        int missingIncomplete = counts.getOrDefault(DependencyChangeType.MISSING_IN_INCOMPLETE_GRAPH, 0);
        if (missingIncomplete > 0) {
            unverified.add(missingIncomplete + " dependency entry/entries absent in an incomplete graph (not scored as removal).");
        }
        return Math.min(100, total);
    }

    private int addFactor(
            EnumMap<DependencyChangeType, Integer> counts,
            DependencyChangeType type,
            int unitWeight,
            int cap,
            String label,
            List<RiskScoreFactor> factors,
            List<String> negative
    ) {
        int count = counts.getOrDefault(type, 0);
        if (count <= 0) {
            return 0;
        }
        int contribution = Math.min(cap, count * unitWeight);
        String explanation = count + " " + label + " (weight " + unitWeight + ", cap " + cap + " -> +" + contribution + ").";
        factors.add(new RiskScoreFactor(type.name(), count, unitWeight, cap, contribution, explanation));
        if (type == DependencyChangeType.NEWLY_UNRESOLVED || type == DependencyChangeType.REMOVED) {
            negative.add(explanation);
        }
        return contribution;
    }

    private UpgradeRiskAssessment aggregateProject(
            GraphComparisonResponse comparison,
            List<ContextRiskAssessment> contextAssessments,
            List<DiagnosticResponse> diagnostics,
            ApiCompatibilityAnalysisResult apiResult
    ) {
        if (contextAssessments.isEmpty()) {
            return new UpgradeRiskAssessment(
                    comparison.project(),
                    RiskCategory.INSUFFICIENT_EVIDENCE,
                    null,
                    ConfidenceLevel.LOW,
                    0, 0, 0, 0,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of("No build contexts were available for risk assessment."),
                    List.of(),
                    List.of(),
                    List.copyOf(diagnostics),
                    "Insufficient evidence: no build contexts were evaluated.",
                    UpgradeRiskAssessment.DEFAULT_COMPATIBILITY_NOTE
            );
        }

        int validatedContexts = 0;
        int unverifiedContexts = 0;
        int highOrCritical = 0;
        Integer maxScore = null;
        boolean hasInsufficient = false;
        RiskCategory worstConfirmed = RiskCategory.LOW;

        Set<String> positive = new LinkedHashSet<>();
        Set<String> negative = new LinkedHashSet<>();
        Set<String> unverified = new LinkedHashSet<>();
        Set<ValidationStage> failedStages = new LinkedHashSet<>();
        List<RiskScoreFactor> allFactors = new ArrayList<>();

        for (ContextRiskAssessment ca : contextAssessments) {
            if ("PASSED".equals(ca.validationOutcome()) || "REGRESSION_DETECTED".equals(ca.validationOutcome())) {
                validatedContexts++;
            } else {
                unverifiedContexts++;
            }
            if (ca.riskCategory() == RiskCategory.HIGH || ca.riskCategory() == RiskCategory.CRITICAL) {
                highOrCritical++;
            }
            if (ca.score() != null) {
                maxScore = maxScore == null ? ca.score() : Math.max(maxScore, ca.score());
            }
            if (ca.riskCategory() == RiskCategory.INSUFFICIENT_EVIDENCE) {
                hasInsufficient = true;
            } else if (severityRank(ca.riskCategory()) > severityRank(worstConfirmed)) {
                worstConfirmed = ca.riskCategory();
            }
            positive.addAll(ca.positiveEvidence());
            negative.addAll(ca.negativeEvidence());
            unverified.addAll(ca.unverifiedAreas());
            failedStages.addAll(ca.failedStages());
            allFactors.addAll(ca.factors());
        }

        RiskCategory overallCategory;
        Integer overallScore;
        if (worstConfirmed == RiskCategory.CRITICAL || worstConfirmed == RiskCategory.HIGH) {
            overallCategory = worstConfirmed;
            overallScore = maxScore;
        } else if (hasInsufficient) {
            overallCategory = RiskCategory.INSUFFICIENT_EVIDENCE;
            overallScore = null;
        } else {
            overallCategory = worstConfirmed;
            overallScore = maxScore;
        }

        ConfidenceLevel overallConfidence = contextAssessments.stream()
                .map(ContextRiskAssessment::confidence)
                .min(Comparator.comparingInt(UpgradeRiskAssessor::confidenceRank))
                .orElse(ConfidenceLevel.LOW);

        // Incorporate API compatibility findings transparently without letting UNRESOLVED/INSUFFICIENT inflate score.
        if (apiResult != null) {
            if (apiResult.confirmedBreakingCount() > 0) {
                int contribution = Math.min(CAP_API_CONFIRMED_BREAKING,
                        apiResult.confirmedBreakingCount() * W_API_CONFIRMED_BREAKING);
                String desc = apiResult.confirmedBreakingCount()
                        + " confirmed API-breaking change(s) detected against application source code (weight "
                        + W_API_CONFIRMED_BREAKING + ", cap " + CAP_API_CONFIRMED_BREAKING + " -> +" + contribution + ").";
                allFactors.add(new RiskScoreFactor(
                        "API_CONFIRMED_BREAKING_CHANGE",
                        apiResult.confirmedBreakingCount(),
                        W_API_CONFIRMED_BREAKING,
                        CAP_API_CONFIRMED_BREAKING,
                        contribution,
                        desc
                ));
                negative.add(desc);
                int base = overallScore == null ? 0 : overallScore;
                overallScore = Math.min(100, base + contribution);
                RiskCategory fromScore = scoreToCategory(overallScore);
                if (severityRank(fromScore) >= severityRank(RiskCategory.HIGH)) {
                    overallCategory = fromScore;
                } else if (severityRank(overallCategory) < severityRank(RiskCategory.HIGH)) {
                    overallCategory = RiskCategory.HIGH;
                }
            }
            if (apiResult.potentialBreakingCount() > 0) {
                int contribution = Math.min(CAP_API_POTENTIAL_BREAKING,
                        apiResult.potentialBreakingCount() * W_API_POTENTIAL_BREAKING);
                String desc = apiResult.potentialBreakingCount()
                        + " potential API-breaking change(s) detected (external superclass/interface could not be ruled out; weight "
                        + W_API_POTENTIAL_BREAKING + ", cap " + CAP_API_POTENTIAL_BREAKING + " -> +" + contribution + ").";
                allFactors.add(new RiskScoreFactor(
                        "API_POTENTIAL_BREAKING_CHANGE",
                        apiResult.potentialBreakingCount(),
                        W_API_POTENTIAL_BREAKING,
                        CAP_API_POTENTIAL_BREAKING,
                        contribution,
                        desc
                ));
                negative.add(desc);
                if (overallScore != null) {
                    overallScore = Math.min(100, overallScore + contribution);
                    RiskCategory fromScore = scoreToCategory(overallScore);
                    if (severityRank(fromScore) > severityRank(overallCategory)) {
                        overallCategory = fromScore;
                    }
                }
            }
            if (apiResult.unresolvedCount() > 0) {
                unverified.add(apiResult.unresolvedCount()
                        + " unresolved source API reference(s) recorded (not scored as breaking changes).");
            }
            if (apiResult.insufficientEvidenceCount() > 0) {
                unverified.add(apiResult.insufficientEvidenceCount()
                        + " dependency API comparison(s) had insufficient artifact metadata (not scored as compatible).");
                if (overallConfidence == ConfidenceLevel.HIGH) {
                    overallConfidence = ConfidenceLevel.MEDIUM;
                }
            }
            if (apiResult.compatibleCount() > 0) {
                positive.add(apiResult.compatibleCount()
                        + " referenced dependency API element(s) verified compatible across original and upgraded JAR metadata.");
            }
        }

        String explanation = "Project-level risk is " + overallCategory
                + (overallScore != null ? " (score=" + overallScore + "/100)" : " (score unavailable)")
                + " with " + overallConfidence + " confidence across " + contextAssessments.size()
                + " build context(s) (" + validatedContexts + " conclusively validated, "
                + unverifiedContexts + " unverified/inconclusive, "
                + highOrCritical + " high/critical).";
        if (apiResult != null && (apiResult.confirmedBreakingCount() > 0
                || apiResult.potentialBreakingCount() > 0
                || apiResult.insufficientEvidenceCount() > 0
                || apiResult.unresolvedCount() > 0)) {
            explanation += " API compatibility: confirmedBreaking=" + apiResult.confirmedBreakingCount()
                    + ", potentialBreaking=" + apiResult.potentialBreakingCount()
                    + ", compatible=" + apiResult.compatibleCount()
                    + ", unresolved=" + apiResult.unresolvedCount()
                    + ", insufficientEvidence=" + apiResult.insufficientEvidenceCount() + ".";
        }

        return new UpgradeRiskAssessment(
                comparison.project(),
                overallCategory,
                overallScore,
                overallConfidence,
                contextAssessments.size(),
                validatedContexts,
                unverifiedContexts,
                highOrCritical,
                List.copyOf(allFactors),
                List.copyOf(positive),
                List.copyOf(negative),
                List.copyOf(unverified),
                List.copyOf(failedStages),
                List.copyOf(contextAssessments),
                List.copyOf(diagnostics),
                explanation,
                UpgradeRiskAssessment.DEFAULT_COMPATIBILITY_NOTE
        );
    }

    private EnumMap<DependencyChangeType, Integer> countByType(List<DependencyChangeResponse> changes) {
        EnumMap<DependencyChangeType, Integer> counts = new EnumMap<>(DependencyChangeType.class);
        for (DependencyChangeResponse c : changes) {
            counts.merge(c.changeType(), 1, Integer::sum);
        }
        return counts;
    }

    private boolean isMavenFailure(ValidationResultStatus status) {
        return status == ValidationResultStatus.DEPENDENCY_RESOLUTION_FAILED
                || status == ValidationResultStatus.COMPILATION_FAILED
                || status == ValidationResultStatus.TEST_FAILED;
    }

    private boolean isNonConclusive(ValidationResultStatus status) {
        return status == ValidationResultStatus.TIMED_OUT
                || status == ValidationResultStatus.INFRASTRUCTURE_FAILED
                || status == ValidationResultStatus.CANCELLED;
    }

    private int validationFailureWeight(ValidationResultStatus status) {
        return switch (status) {
            case COMPILATION_FAILED -> W_COMPILE_FAILURE;
            case DEPENDENCY_RESOLUTION_FAILED -> W_DEP_RES_FAILURE;
            case TEST_FAILED -> W_TEST_FAILURE;
            default -> 0;
        };
    }

    private RiskCategory scoreToCategory(int score) {
        if (score >= 70) return RiskCategory.CRITICAL;
        if (score >= 45) return RiskCategory.HIGH;
        if (score >= 20) return RiskCategory.MEDIUM;
        return RiskCategory.LOW;
    }

    private ConfidenceLevel computeConfidence(
            String comparisonConfidence,
            boolean validationConclusivePass,
            boolean confirmedRegression
    ) {
        if (confirmedRegression) {
            return "FULL".equals(comparisonConfidence) ? ConfidenceLevel.HIGH : ConfidenceLevel.MEDIUM;
        }
        if ("FULL".equals(comparisonConfidence) && validationConclusivePass) {
            return ConfidenceLevel.HIGH;
        }
        if ("UNAVAILABLE".equals(comparisonConfidence)) {
            return ConfidenceLevel.UNKNOWN;
        }
        if ("PARTIAL".equals(comparisonConfidence) || validationConclusivePass) {
            return ConfidenceLevel.MEDIUM;
        }
        return ConfidenceLevel.LOW;
    }

    private int severityRank(RiskCategory category) {
        return switch (category) {
            case LOW -> 0;
            case MEDIUM -> 1;
            case HIGH -> 2;
            case CRITICAL -> 3;
            case INSUFFICIENT_EVIDENCE -> -1;
        };
    }

    private static int confidenceRank(ConfidenceLevel level) {
        return switch (level) {
            case UNKNOWN -> -1;
            case LOW -> 0;
            case MEDIUM -> 1;
            case HIGH -> 2;
        };
    }

    private String buildContextExplanation(
            String contextId,
            RiskCategory category,
            Integer score,
            ConfidenceLevel confidence,
            String compConfidence,
            String valOutcome,
            List<String> negative,
            List<String> unverified
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("Context ").append(contextId)
                .append(" assessed as ").append(category);
        if (score != null) {
            sb.append(" (score=").append(score).append("/100)");
        }
        sb.append(" with ").append(confidence)
                .append(" confidence (comparison=").append(compConfidence)
                .append(", validation=").append(valOutcome).append(").");
        if (!negative.isEmpty()) {
            sb.append(" Key risks: ").append(String.join(" ", negative));
        }
        if (!unverified.isEmpty()) {
            sb.append(" Unverified: ").append(String.join(" ", unverified));
        }
        return sb.toString();
    }
}
