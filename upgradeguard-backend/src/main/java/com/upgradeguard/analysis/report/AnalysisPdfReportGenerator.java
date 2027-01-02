package com.upgradeguard.analysis.report;

import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.StageExecutionRecord;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding;
import com.upgradeguard.impact.comparison.dto.GraphComparisonSummaryResponse;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService.ImpactFindingDto;
import com.upgradeguard.impact.risk.dto.RiskCategory;
import com.upgradeguard.impact.risk.dto.RiskScoreFactor;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.validation.dto.ValidationResponse;
import com.upgradeguard.validation.dto.ValidationSummaryResponse;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Generates professional, multi-page A4 PDF reports for completed UpgradeGuard analyses
 * using Apache PDFBox. Redacts credentials/tokens, sanitizes filenames and Unicode glyphs,
 * wraps long text, caps very large lists safely, and adds headers/footers with page numbers.
 */
@Component
public class AnalysisPdfReportGenerator {

    private static final PDRectangle PAGE_SIZE = PDRectangle.A4;
    private static final float MARGIN = 44f;
    private static final float CONTENT_WIDTH = PAGE_SIZE.getWidth() - 2 * MARGIN;
    private static final float TOP_Y = PAGE_SIZE.getHeight() - MARGIN - 18f;
    private static final float BOTTOM_Y = MARGIN + 26f;
    private static final int MAX_LIST_ITEMS = 200;
    private static final Pattern SAFE_FILENAME = Pattern.compile("[^A-Za-z0-9._-]");
    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private static final Color BRAND_DARK = new Color(20, 33, 61);
    private static final Color BRAND_ACCENT = new Color(37, 99, 235);
    private static final Color TEXT_MAIN = new Color(30, 41, 59);
    private static final Color TEXT_MUTED = new Color(100, 116, 139);
    private static final Color LINE_LIGHT = new Color(226, 232, 240);
    private static final Color BG_SOFT = new Color(248, 250, 252);

    public byte[] generatePdf(AnalysisResponse analysis, List<ImpactFindingDto> persistedFindings) {
        if (analysis == null) {
            throw new IllegalArgumentException("AnalysisResponse is required for PDF report generation.");
        }
        List<ImpactFindingDto> findings = persistedFindings == null ? List.of() : persistedFindings;

        try (PDDocument doc = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDFont mono = new PDType1Font(Standard14Fonts.FontName.COURIER);

            PdfCursor cursor = new PdfCursor(doc, regular, bold, mono);
            cursor.startNewPage();

            drawCoverBanner(cursor, analysis);
            drawTableOfContents(cursor);

            drawExecutiveSummary(cursor, analysis);
            drawDependencyAnalysis(cursor, analysis);
            drawBuildContextAnalysis(cursor, analysis);
            drawApiCompatibilitySection(cursor, analysis.apiCompatibility());
            drawPersistedFindingsSection(cursor, findings);
            drawDockerValidationSection(cursor, analysis.validation());
            drawRiskAssessmentSection(cursor, analysis.riskAssessment());
            drawLimitationsSection(cursor, analysis);

            cursor.closeCurrent();
            addHeadersAndFooters(doc, regular, bold, analysis.analysisId());

            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to generate PDF report for analysis " + analysis.analysisId(), e);
        }
    }

    public String buildSafeFilename(String analysisId) {
        String raw = (analysisId == null || analysisId.isBlank()) ? "analysis" : analysisId.trim();
        String safe = SAFE_FILENAME.matcher(raw).replaceAll("_");
        if (safe.length() > 64) {
            safe = safe.substring(0, 64);
        }
        if (safe.isBlank()) {
            safe = "analysis";
        }
        return "upgradeguard-report-" + safe + ".pdf";
    }

    private void drawCoverBanner(PdfCursor c, AnalysisResponse analysis) throws IOException {
        float bannerHeight = 108f;
        float yTop = c.y;
        c.stream.setNonStrokingColor(BRAND_DARK);
        c.stream.addRect(MARGIN, yTop - bannerHeight, CONTENT_WIDTH, bannerHeight);
        c.stream.fill();

        c.writeAt("UPGRADEGUARD", MARGIN + 18, yTop - 28, c.bold, 11, new Color(147, 197, 253));
        c.writeAt("Dependency Upgrade Impact Report", MARGIN + 18, yTop - 54, c.bold, 20, Color.WHITE);
        String repo = analysis.project() != null && analysis.project().repositoryUrl() != null
                ? sanitizeText(analysis.project().repositoryUrl())
                : "Uploaded Maven Project";
        c.writeAt(truncate(repo, 76), MARGIN + 18, yTop - 78, c.regular, 9.5f, new Color(226, 232, 240));
        c.writeAt("Analysis ID: " + sanitizeText(analysis.analysisId())
                        + "   |   Generated: " + TS_FORMAT.format(Instant.now()),
                MARGIN + 18, yTop - 94, c.regular, 8.5f, new Color(203, 213, 225));

        RiskCategory riskCat = analysis.riskAssessment() == null ? null : analysis.riskAssessment().riskCategory();
        Color badgeColor = riskBadgeColor(riskCat);
        String badgeText = riskCat == null ? "UNKNOWN" : riskCat.name();
        float badgeW = 118f;
        float badgeH = 26f;
        float badgeX = MARGIN + CONTENT_WIDTH - badgeW - 16f;
        float badgeY = yTop - 54f;
        c.stream.setNonStrokingColor(badgeColor);
        c.stream.addRect(badgeX, badgeY, badgeW, badgeH);
        c.stream.fill();
        c.writeAt("RISK: " + truncate(badgeText, 14), badgeX + 8, badgeY + 9, c.bold, 8.5f, Color.WHITE);

        c.y = yTop - bannerHeight - 20f;
    }

    private void drawTableOfContents(PdfCursor c) throws IOException {
        c.drawSectionBox(
                "Contents",
                List.of(
                        "1. Executive Summary",
                        "2. Dependency Analysis & Upgrade Proposals",
                        "3. Build Context Analysis & Reduction",
                        "4. Source-Code & API Compatibility",
                        "5. Persisted Impact Findings",
                        "6. Docker Validation Results",
                        "7. Risk Assessment & Evidence",
                        "8. Limitations & Disclaimers"
                )
        );
    }

    private void drawExecutiveSummary(PdfCursor c, AnalysisResponse analysis) throws IOException {
        c.drawHeading("1. Executive Summary");
        UpgradeRiskAssessment risk = analysis.riskAssessment();
        c.drawKeyValue("Analysis ID", safe(analysis.analysisId()));
        c.drawKeyValue("Overall Status", analysis.overallStatus() == null ? "UNKNOWN" : analysis.overallStatus().name());
        c.drawKeyValue("Repository", analysis.project() == null || analysis.project().repositoryUrl() == null
                ? "Not specified" : analysis.project().repositoryUrl());
        c.drawKeyValue("Commit SHA", analysis.project() == null || analysis.project().commitSha() == null
                ? "Not available" : analysis.project().commitSha());
        c.drawKeyValue("Risk Category", risk == null || risk.riskCategory() == null ? "UNKNOWN" : risk.riskCategory().name());
        c.drawKeyValue("Risk Score", risk == null || risk.score() == null ? "Unavailable (insufficient evidence)" : risk.score() + " / 100");
        c.drawKeyValue("Confidence Level", risk == null || risk.confidence() == null ? "UNKNOWN" : risk.confidence().name());
        if (analysis.contextSummary() != null) {
            c.drawKeyValue("Build Contexts", String.valueOf(analysis.contextSummary().totalContexts()));
        }
        c.space(8);
    }

    private void drawDependencyAnalysis(PdfCursor c, AnalysisResponse analysis) throws IOException {
        c.drawHeading("2. Dependency Analysis & Upgrade Proposals");
        if (analysis.graphComparison() != null && analysis.graphComparison().summary() != null) {
            GraphComparisonSummaryResponse s = analysis.graphComparison().summary();
            c.drawKeyValue("Contexts Compared", String.valueOf(s.totalContexts()));
            c.drawKeyValue("Modules Compared", String.valueOf(s.totalModules()));
            c.drawKeyValue("Version Changes", String.valueOf(s.versionChanges()));
            c.drawKeyValue("Added / Removed", s.addedDependencies() + " added / " + s.removedDependencies() + " removed");
            c.drawKeyValue("Scope / Relationship", s.scopeChanges() + " scope / " + s.relationshipChanges() + " relationship");
            c.drawKeyValue("Newly Unresolved", String.valueOf(s.newlyUnresolvedArtifacts()));
        } else {
            c.drawParagraph("Graph comparison summary was not available for this analysis.", TEXT_MUTED);
        }

        c.space(6);
        List<AppliedUpgradeResponse> upgrades = analysis.upgrades();
        if (upgrades == null || upgrades.isEmpty()) {
            c.drawParagraph("No upgrade proposals recorded.", TEXT_MUTED);
        } else {
            c.drawSubHeading("Upgrade Proposals");
            int limit = Math.min(upgrades.size(), MAX_LIST_ITEMS);
            for (int i = 0; i < limit; i++) {
                AppliedUpgradeResponse u = upgrades.get(i);
                if (u == null) {
                    continue;
                }
                String line = safe(u.groupId()) + ":" + safe(u.artifactId())
                        + "  " + safe(u.previousVersion()) + " -> " + safe(u.updatedVersion() != null ? u.updatedVersion() : u.targetVersion())
                        + "  [" + (u.status() == null ? "UNKNOWN" : u.status().name()) + "]";
                c.drawBullet(line);
            }
            if (upgrades.size() > limit) {
                c.drawParagraph("... truncated " + (upgrades.size() - limit) + " additional proposal(s).", TEXT_MUTED);
            }
        }
        c.space(8);
    }

    private void drawBuildContextAnalysis(PdfCursor c, AnalysisResponse analysis) throws IOException {
        c.drawHeading("3. Build Context Analysis & Reduction");
        if (analysis.contextSummary() != null) {
            c.drawKeyValue("Total Contexts", String.valueOf(analysis.contextSummary().totalContexts()));
            c.drawKeyValue("Context Limit", String.valueOf(analysis.contextSummary().maxContextsLimit()));
            c.drawKeyValue("Truncated", analysis.contextSummary().truncated() ? "YES" : "NO");
        }
        if (analysis.contextReduction() != null && analysis.contextReduction().summary() != null) {
            var r = analysis.contextReduction().summary();
            c.drawKeyValue("Original -> Representative",
                    r.originalContextCount() + " -> " + r.selectedRepresentativeCount());
        } else {
            c.drawParagraph("Context reduction summary was not available.", TEXT_MUTED);
        }
        if (analysis.stageExecutions() != null && !analysis.stageExecutions().isEmpty()) {
            c.space(4);
            c.drawSubHeading("Pipeline Stage Executions");
            for (StageExecutionRecord st : analysis.stageExecutions()) {
                if (st == null) {
                    continue;
                }
                c.drawBullet(safe(st.stage()) + " [" + (st.status() == null ? "UNKNOWN" : st.status().name())
                        + ", " + st.durationMs() + " ms] - " + safe(st.detail()));
            }
        }
        c.space(8);
    }

    private void drawApiCompatibilitySection(PdfCursor c, ApiCompatibilityAnalysisResult api) throws IOException {
        c.drawHeading("4. Source-Code & API Compatibility");
        if (api == null) {
            c.drawParagraph("Source-code and API compatibility analysis was not executed for this run.", TEXT_MUTED);
            c.space(8);
            return;
        }
        c.drawKeyValue("Status", safe(api.status()));
        c.drawKeyValue("Dependencies Analyzed", String.valueOf(api.analyzedDependencies()));
        c.drawKeyValue("Source Files Analyzed", String.valueOf(api.sourceFilesAnalyzed()));
        c.drawKeyValue("Confirmed Breaking", String.valueOf(api.confirmedBreakingCount()));
        c.drawKeyValue("Potential Breaking", String.valueOf(api.potentialBreakingCount()));
        c.drawKeyValue("Compatible", String.valueOf(api.compatibleCount()));
        c.drawKeyValue("Unresolved / Insufficient", api.unresolvedCount() + " unresolved / " + api.insufficientEvidenceCount() + " insufficient");

        if (!api.findings().isEmpty()) {
            c.space(4);
            c.drawSubHeading("Key Compatibility Findings");
            int limit = Math.min(api.findings().size(), MAX_LIST_ITEMS);
            for (int i = 0; i < limit; i++) {
                ApiCompatibilityFinding f = api.findings().get(i);
                if (f == null) {
                    continue;
                }
                String loc = f.sourceFile() == null ? "" : " (" + f.sourceFile()
                        + (f.lineNumber() != null && f.lineNumber() > 0 ? ":" + f.lineNumber() : "") + ")";
                String line = "[" + f.compatibilityStatus() + " | " + f.confidenceLevel() + "] "
                        + safe(f.groupId()) + ":" + safe(f.artifactId())
                        + " " + safe(f.originalVersion()) + "->" + safe(f.upgradedVersion())
                        + (f.affectedClass() != null ? " | " + f.affectedClass() : "")
                        + (f.affectedMember() != null ? "#" + f.affectedMember() : "")
                        + loc + " - " + safe(f.explanation());
                c.drawBullet(line);
            }
            if (api.findings().size() > limit) {
                c.drawParagraph("... truncated " + (api.findings().size() - limit) + " additional API finding(s).", TEXT_MUTED);
            }
        }
        c.space(8);
    }

    private void drawPersistedFindingsSection(PdfCursor c, List<ImpactFindingDto> findings) throws IOException {
        c.drawHeading("5. Persisted Impact Findings");
        if (findings.isEmpty()) {
            c.drawParagraph("No relational impact findings were persisted for this analysis run.", TEXT_MUTED);
            c.space(8);
            return;
        }
        c.drawKeyValue("Total Persisted Findings", String.valueOf(findings.size()));
        int limit = Math.min(findings.size(), MAX_LIST_ITEMS);
        for (int i = 0; i < limit; i++) {
            ImpactFindingDto f = findings.get(i);
            if (f == null) {
                continue;
            }
            String line = "[" + safe(f.dimension()) + " | " + safe(f.findingCode())
                    + " | " + safe(f.riskCategory()) + " | " + safe(f.confidenceLevel()) + "] "
                    + safe(f.moduleSourceFile()) + " - " + safe(f.summary());
            c.drawBullet(line);
        }
        if (findings.size() > limit) {
            c.drawParagraph("... truncated " + (findings.size() - limit) + " additional persisted finding(s).", TEXT_MUTED);
        }
        c.space(8);
    }

    private void drawDockerValidationSection(PdfCursor c, ValidationResponse validation) throws IOException {
        c.drawHeading("6. Docker Validation Results");
        if (validation == null) {
            c.drawParagraph("Docker validation was not executed or was unavailable for this analysis.", TEXT_MUTED);
            c.space(8);
            return;
        }
        c.drawKeyValue("Overall Validation Status", safe(validation.overallStatus()));
        if (validation.summary() != null) {
            ValidationSummaryResponse s = validation.summary();
            c.drawKeyValue("Representatives Validated", String.valueOf(s.validatedRepresentativeContexts()));
            c.drawKeyValue("Passed / Regressions", s.passedRepresentatives() + " passed / " + s.regressionCount() + " regression(s)");
            c.drawKeyValue("Inconclusive / Timed Out", s.inconclusiveCount() + " inconclusive / " + s.timedOutCount() + " timed out");
            c.drawKeyValue("Infrastructure Failures", String.valueOf(s.infrastructureFailureCount()));
        }
        if (validation.compatibilityNote() != null && !validation.compatibilityNote().isBlank()) {
            c.drawParagraph(validation.compatibilityNote(), TEXT_MUTED);
        }
        c.space(8);
    }

    private void drawRiskAssessmentSection(PdfCursor c, UpgradeRiskAssessment risk) throws IOException {
        c.drawHeading("7. Risk Assessment & Evidence");
        if (risk == null) {
            c.drawParagraph("Risk assessment details were not available.", TEXT_MUTED);
            c.space(8);
            return;
        }
        c.drawKeyValue("Category / Score", risk.riskCategory() + " / "
                + (risk.score() == null ? "N/A" : risk.score() + "/100"));
        c.drawKeyValue("Confidence", String.valueOf(risk.confidence()));
        if (risk.explanation() != null && !risk.explanation().isBlank()) {
            c.drawParagraph(risk.explanation(), TEXT_MAIN);
        }
        if (!risk.contributingFactors().isEmpty()) {
            c.space(4);
            c.drawSubHeading("Contributing Factors");
            for (RiskScoreFactor f : risk.contributingFactors()) {
                c.drawBullet(safe(f.factor()) + ": +" + f.contribution() + " (count=" + f.count() + ") - " + safe(f.explanation()));
            }
        }
        if (!risk.unverifiedAreas().isEmpty()) {
            c.space(4);
            c.drawSubHeading("Unverified Areas");
            for (String u : risk.unverifiedAreas()) {
                c.drawBullet(u);
            }
        }
        c.space(8);
    }

    private void drawLimitationsSection(PdfCursor c, AnalysisResponse analysis) throws IOException {
        c.drawHeading("8. Limitations & Disclaimers");
        c.drawParagraph(
                analysis.compatibilityNote() == null || analysis.compatibilityNote().isBlank()
                        ? AnalysisResponse.DEFAULT_COMPATIBILITY_NOTE
                        : analysis.compatibilityNote(),
                TEXT_MAIN
        );
        if (analysis.diagnostics() != null && !analysis.diagnostics().isEmpty()) {
            c.space(4);
            c.drawSubHeading("Diagnostics (" + analysis.diagnostics().size() + ")");
            int limit = Math.min(analysis.diagnostics().size(), 50);
            for (int i = 0; i < limit; i++) {
                DiagnosticResponse d = analysis.diagnostics().get(i);
                if (d == null) {
                    continue;
                }
                c.drawBullet("[" + safe(d.severity()) + "] " + safe(d.sourceFile()) + ": " + safe(d.message()));
            }
            if (analysis.diagnostics().size() > limit) {
                c.drawParagraph("... truncated " + (analysis.diagnostics().size() - limit) + " additional diagnostic(s).", TEXT_MUTED);
            }
        }
    }

    private void addHeadersAndFooters(PDDocument doc, PDFont regular, PDFont bold, String analysisId) throws IOException {
        int totalPages = doc.getNumberOfPages();
        String safeId = sanitizeText(analysisId);
        for (int i = 0; i < totalPages; i++) {
            PDPage page = doc.getPage(i);
            try (PDPageContentStream cs = new PDPageContentStream(
                    doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                if (i > 0) {
                    cs.beginText();
                    cs.setFont(bold, 8f);
                    cs.setNonStrokingColor(TEXT_MUTED);
                    cs.newLineAtOffset(MARGIN, PAGE_SIZE.getHeight() - 28f);
                    cs.showText("UpgradeGuard Analysis Report  |  " + safeId);
                    cs.endText();

                    cs.setStrokingColor(LINE_LIGHT);
                    cs.moveTo(MARGIN, PAGE_SIZE.getHeight() - 34f);
                    cs.lineTo(MARGIN + CONTENT_WIDTH, PAGE_SIZE.getHeight() - 34f);
                    cs.stroke();
                }

                cs.setStrokingColor(LINE_LIGHT);
                cs.moveTo(MARGIN, MARGIN + 14f);
                cs.lineTo(MARGIN + CONTENT_WIDTH, MARGIN + 14f);
                cs.stroke();

                cs.beginText();
                cs.setFont(regular, 8f);
                cs.setNonStrokingColor(TEXT_MUTED);
                cs.newLineAtOffset(MARGIN, MARGIN + 4f);
                cs.showText("Confidential - Generated by UpgradeGuard");
                cs.endText();

                String pageLabel = "Page " + (i + 1) + " of " + totalPages;
                float textWidth = regular.getStringWidth(pageLabel) / 1000f * 8f;
                cs.beginText();
                cs.setFont(regular, 8f);
                cs.setNonStrokingColor(TEXT_MUTED);
                cs.newLineAtOffset(MARGIN + CONTENT_WIDTH - textWidth, MARGIN + 4f);
                cs.showText(pageLabel);
                cs.endText();
            }
        }
    }

    private static Color riskBadgeColor(RiskCategory category) {
        if (category == null) {
            return new Color(100, 116, 139);
        }
        return switch (category) {
            case LOW -> new Color(22, 163, 74);
            case MEDIUM -> new Color(217, 119, 6);
            case HIGH -> new Color(234, 88, 12);
            case CRITICAL -> new Color(220, 38, 38);
            case INSUFFICIENT_EVIDENCE -> new Color(71, 85, 105);
        };
    }

    static String sanitizeText(String raw) {
        if (raw == null) {
            return "";
        }
        String redacted = DependencyContextGraphApiService.sanitize(raw);
        StringBuilder sb = new StringBuilder(redacted.length());
        for (int i = 0; i < redacted.length(); ) {
            int cp = redacted.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\r' || cp == '\n' || cp == '\t') {
                sb.append(' ');
            } else if (cp >= 32 && cp <= 126) {
                sb.append((char) cp);
            } else if (cp == '\u2013' || cp == '\u2014' || cp == '\u2212') {
                sb.append('-');
            } else if (cp == '\u2192') {
                sb.append("->");
            } else if (cp == '\u00AD') {
                // Omit soft hyphen (invisible formatting code point).
            } else if (cp >= 160 && cp <= 255) {
                sb.append((char) cp);
            } else {
                sb.append('?');
            }
        }
        return sb.toString();
    }

    private static String safe(String s) {
        return s == null || s.isBlank() ? "-" : sanitizeText(s);
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s == null ? "" : s;
        }
        return s.substring(0, max - 3) + "...";
    }

    private static final class PdfCursor {
        final PDDocument doc;
        final PDFont regular;
        final PDFont bold;
        final PDFont mono;
        PDPageContentStream stream;
        float y;

        PdfCursor(PDDocument doc, PDFont regular, PDFont bold, PDFont mono) {
            this.doc = doc;
            this.regular = regular;
            this.bold = bold;
            this.mono = mono;
        }

        void startNewPage() throws IOException {
            closeCurrent();
            PDPage page = new PDPage(PAGE_SIZE);
            doc.addPage(page);
            stream = new PDPageContentStream(doc, page);
            y = TOP_Y;
        }

        void ensureSpace(float needed) throws IOException {
            if (y - needed < BOTTOM_Y) {
                startNewPage();
            }
        }

        void closeCurrent() throws IOException {
            if (stream != null) {
                stream.close();
                stream = null;
            }
        }

        void space(float pts) {
            y -= pts;
        }

        void writeAt(String text, float x, float baselineY, PDFont font, float size, Color color) throws IOException {
            stream.beginText();
            stream.setFont(font, size);
            stream.setNonStrokingColor(color);
            stream.newLineAtOffset(x, baselineY);
            stream.showText(sanitizeText(text));
            stream.endText();
        }

        void drawHeading(String title) throws IOException {
            ensureSpace(32f);
            writeAt(title, MARGIN, y - 12f, bold, 12.5f, BRAND_DARK);
            stream.setStrokingColor(BRAND_ACCENT);
            stream.setLineWidth(1.2f);
            stream.moveTo(MARGIN, y - 17f);
            stream.lineTo(MARGIN + CONTENT_WIDTH, y - 17f);
            stream.stroke();
            stream.setLineWidth(0.5f);
            y -= 28f;
        }

        void drawSubHeading(String title) throws IOException {
            ensureSpace(20f);
            writeAt(title, MARGIN, y - 10f, bold, 10f, BRAND_DARK);
            y -= 16f;
        }

        void drawSectionBox(String title, List<String> items) throws IOException {
            float height = 24f + items.size() * 13f;
            ensureSpace(height + 10f);
            stream.setNonStrokingColor(BG_SOFT);
            stream.addRect(MARGIN, y - height, CONTENT_WIDTH, height);
            stream.fill();
            stream.setStrokingColor(LINE_LIGHT);
            stream.addRect(MARGIN, y - height, CONTENT_WIDTH, height);
            stream.stroke();

            writeAt(title, MARGIN + 12f, y - 15f, bold, 10f, BRAND_DARK);
            float iy = y - 30f;
            for (String item : items) {
                writeAt(item, MARGIN + 16f, iy, regular, 8.8f, TEXT_MAIN);
                iy -= 13f;
            }
            y -= height + 14f;
        }

        void drawKeyValue(String key, String value) throws IOException {
            List<String> wrapped = wrapText(sanitizeText(value), regular, 9f, CONTENT_WIDTH - 150f);
            for (int i = 0; i < wrapped.size(); i++) {
                ensureSpace(14f);
                if (i == 0) {
                    writeAt(key, MARGIN, y - 9f, bold, 9f, TEXT_MUTED);
                }
                writeAt(wrapped.get(i), MARGIN + 150f, y - 9f, regular, 9f, TEXT_MAIN);
                y -= 13f;
            }
        }

        void drawParagraph(String text, Color color) throws IOException {
            List<String> lines = wrapText(sanitizeText(text), regular, 9f, CONTENT_WIDTH);
            for (String line : lines) {
                ensureSpace(14f);
                writeAt(line, MARGIN, y - 9f, regular, 9f, color);
                y -= 13f;
            }
        }

        void drawBullet(String text) throws IOException {
            List<String> lines = wrapText(sanitizeText(text), regular, 8.5f, CONTENT_WIDTH - 14f);
            for (int i = 0; i < lines.size(); i++) {
                ensureSpace(13f);
                if (i == 0) {
                    writeAt("-", MARGIN + 2f, y - 8.5f, bold, 8.5f, BRAND_ACCENT);
                }
                writeAt(lines.get(i), MARGIN + 12f, y - 8.5f, regular, 8.5f, TEXT_MAIN);
                y -= 11.5f;
            }
        }

        private List<String> wrapText(String text, PDFont font, float fontSize, float maxWidth) throws IOException {
            List<String> result = new ArrayList<>();
            if (text == null || text.isEmpty()) {
                result.add("");
                return result;
            }
            String[] words = text.split("\\s+");
            StringBuilder line = new StringBuilder();
            for (String word : words) {
                String candidate = line.isEmpty() ? word : line + " " + word;
                float width = font.getStringWidth(candidate) / 1000f * fontSize;
                if (width <= maxWidth) {
                    line.setLength(0);
                    line.append(candidate);
                } else {
                    if (!line.isEmpty()) {
                        result.add(line.toString());
                        line.setLength(0);
                    }
                    // Hard-split extremely long tokens (URLs / coordinates) so text never clips off page.
                    if (font.getStringWidth(word) / 1000f * fontSize > maxWidth) {
                        int start = 0;
                        while (start < word.length()) {
                            int end = start + 1;
                            while (end <= word.length()
                                    && font.getStringWidth(word.substring(start, end)) / 1000f * fontSize <= maxWidth) {
                                end++;
                            }
                            end = Math.max(start + 1, end - 1);
                            result.add(word.substring(start, end));
                            start = end;
                        }
                    } else {
                        line.append(word);
                    }
                }
            }
            if (!line.isEmpty()) {
                result.add(line.toString());
            }
            return result;
        }
    }
}
