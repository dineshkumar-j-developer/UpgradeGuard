package com.upgradeguard.impact.analyzer;

import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding;
import com.upgradeguard.impact.analyzer.dto.ApiFindingType;
import com.upgradeguard.impact.analyzer.dto.CompatibilityStatus;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import com.upgradeguard.impact.risk.dto.RiskCategory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps {@link ApiCompatibilityFinding} records to V8 {@code impact_findings}
 * dimensions, risk categories, confidence levels, and structured diagnostic entries.
 *
 * <p>Enforces the invariant that {@link ConfidenceLevel#UNKNOWN} is never mapped to
 * {@link RiskCategory#LOW}.
 */
@Component
public class ImpactMapper {

    public static final String DIMENSION_API_COMPATIBILITY = "API_COMPATIBILITY";
    public static final String DIMENSION_SOURCE_USAGE = "SOURCE_USAGE";

    public MappedImpactFinding map(ApiCompatibilityFinding finding, String defaultModuleSourceFile) {
        String dimension = finding.findingType() == ApiFindingType.UNRESOLVED_REFERENCE
                ? DIMENSION_SOURCE_USAGE
                : DIMENSION_API_COMPATIBILITY;

        ConfidenceLevel confidence = finding.confidenceLevel() == null
                ? ConfidenceLevel.UNKNOWN
                : finding.confidenceLevel();

        RiskCategory risk = mapRisk(finding.compatibilityStatus(), confidence);

        String moduleSourceFile = (finding.sourceFile() != null && !finding.sourceFile().isBlank())
                ? finding.sourceFile()
                : (defaultModuleSourceFile == null || defaultModuleSourceFile.isBlank() ? "pom.xml" : defaultModuleSourceFile);

        List<String> diagnostics = new ArrayList<>();
        diagnostics.add("findingId=" + finding.findingId());
        diagnostics.add("dependency=" + finding.groupId() + ":" + finding.artifactId()
                + ":" + finding.originalVersion() + "->" + finding.upgradedVersion());
        diagnostics.add("status=" + finding.compatibilityStatus().name());
        if (finding.affectedClass() != null && !finding.affectedClass().isBlank()) {
            diagnostics.add("class=" + finding.affectedClass());
        }
        if (finding.affectedMember() != null && !finding.affectedMember().isBlank()) {
            diagnostics.add("member=" + finding.affectedMember());
        }
        if (finding.lineNumber() != null && finding.lineNumber() > 0) {
            diagnostics.add("line=" + finding.lineNumber());
        }
        diagnostics.addAll(finding.evidence());

        return new MappedImpactFinding(
                moduleSourceFile,
                dimension,
                finding.findingType().name(),
                risk,
                confidence,
                finding.signatureHash(),
                finding.explanation(),
                List.copyOf(diagnostics)
        );
    }

    public RiskCategory mapRisk(CompatibilityStatus status, ConfidenceLevel confidence) {
        if (status == null || confidence == ConfidenceLevel.UNKNOWN) {
            return RiskCategory.INSUFFICIENT_EVIDENCE;
        }
        return switch (status) {
            case CONFIRMED_BREAKING_CHANGE -> RiskCategory.CRITICAL;
            case POTENTIAL_BREAKING_CHANGE -> RiskCategory.HIGH;
            case INSUFFICIENT_EVIDENCE, UNRESOLVED -> RiskCategory.INSUFFICIENT_EVIDENCE;
            case COMPATIBLE -> RiskCategory.LOW;
        };
    }

    public record MappedImpactFinding(
            String moduleSourceFile,
            String dimension,
            String findingCode,
            RiskCategory riskCategory,
            ConfidenceLevel confidenceLevel,
            String signatureHash,
            String summary,
            List<String> diagnostics
    ) {
    }
}
