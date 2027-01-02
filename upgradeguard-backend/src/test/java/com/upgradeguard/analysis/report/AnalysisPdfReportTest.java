package com.upgradeguard.analysis.report;

import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.BuildContextSummaryResponse;
import com.upgradeguard.analysis.dto.AnalysisStageStatus;
import com.upgradeguard.analysis.dto.StageExecutionRecord;
import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.common.exception.GlobalExceptionHandler;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding;
import com.upgradeguard.impact.analyzer.dto.ApiFindingType;
import com.upgradeguard.impact.analyzer.dto.CompatibilityStatus;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.dto.GraphComparisonSummaryResponse;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService.ImpactFindingDto;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import com.upgradeguard.impact.risk.dto.RiskCategory;
import com.upgradeguard.impact.risk.dto.RiskScoreFactor;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.security.AuthenticatedUser;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.upgrade.dto.UpgradeApplicationStatus;
import com.upgradeguard.upgrade.dto.VersionControlSource;
import com.upgradeguard.validation.dto.ValidationResponse;
import com.upgradeguard.validation.dto.ValidationSummaryResponse;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AnalysisPdfReportTest {

    private final AnalysisPdfReportGenerator generator = new AnalysisPdfReportGenerator();

    @Test
    void shouldGenerateReadableMultiSectionPdfWithRedactedSecretsAndUnicodeSafety() throws Exception {
        AnalysisResponse analysis = richAnalysis(
                "an-pdf-1",
                "https://alice:superSecretToken@github.com/org/very-long-repository-name-for-wrapping-check",
                AnalysisOverallStatus.COMPLETED
        );
        List<ImpactFindingDto> persisted = List.of(
                new ImpactFindingDto(
                        UUID.randomUUID(), UUID.randomUUID(), "src/main/java/App.java", "ctx-1",
                        "API_COMPATIBILITY", "METHOD_REMOVED", "CRITICAL", "HIGH", "FULL",
                        "SHA-256", "a".repeat(64), "Method removed — see docs → v2", "[]"
                )
        );

        byte[] pdfBytes = generator.generatePdf(analysis, persisted);
        assertTrue(pdfBytes.length > 500);
        assertEquals('%', (char) pdfBytes[0]);
        assertEquals('P', (char) pdfBytes[1]);
        assertEquals('D', (char) pdfBytes[2]);
        assertEquals('F', (char) pdfBytes[3]);

        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            assertTrue(doc.getNumberOfPages() >= 1);
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("UPGRADEGUARD"));
            assertTrue(text.contains("1. Executive Summary"));
            assertTrue(text.contains("2. Dependency Analysis"));
            assertTrue(text.contains("3. Build Context Analysis"));
            assertTrue(text.contains("4. Source-Code & API Compatibility"));
            assertTrue(text.contains("5. Persisted Impact Findings"));
            assertTrue(text.contains("6. Docker Validation Results"));
            assertTrue(text.contains("7. Risk Assessment & Evidence"));
            assertTrue(text.contains("8. Limitations & Disclaimers"));
            assertTrue(text.contains("an-pdf-1"));
            assertTrue(text.contains("com.example.Client"));
            assertTrue(text.contains("METHOD_REMOVED"));
            assertTrue(text.contains("Page 1 of " + doc.getNumberOfPages()));
            // Credential redaction verified in extracted PDF text
            assertFalse(text.contains("superSecretToken"));
        }
    }

    @Test
    void shouldPaginateLargeFindingListsAndHandleMissingOptionalFields() throws Exception {
        List<ApiCompatibilityFinding> manyApi = new ArrayList<>();
        List<ImpactFindingDto> manyPersisted = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            manyApi.add(new ApiCompatibilityFinding(
                    "api-" + i, ApiFindingType.METHOD_REMOVED, "com.example", "lib-" + i, "1.0", "2.0",
                    "com.example.Service" + i, "call" + i + "(1 args)",
                    "src/main/java/App" + i + ".java", i + 1,
                    CompatibilityStatus.CONFIRMED_BREAKING_CHANGE, ConfidenceLevel.HIGH,
                    "Removed method in upgraded dependency version with a long explanation text.",
                    List.of(), String.format("%064x", i)
            ));
            manyPersisted.add(new ImpactFindingDto(
                    UUID.randomUUID(), UUID.randomUUID(), "pom.xml", "ctx-1",
                    "API_COMPATIBILITY", "METHOD_REMOVED", "CRITICAL", "HIGH", "FULL",
                    "SHA-256", String.format("%064x", i), "Persisted finding #" + i, "[]"
            ));
        }

        AnalysisResponse minimal = new AnalysisResponse(
                "an-large", AnalysisOverallStatus.COMPLETED_WITH_WARNINGS,
                null, List.of(), null, null, null, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of(), null,
                new ApiCompatibilityAnalysisResult("COMPLETED", 80, 80, manyApi, 80, 0, 0, 0, 0, List.of())
        );

        byte[] pdf = generator.generatePdf(minimal, manyPersisted);
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertTrue(doc.getNumberOfPages() >= 3, "Expected multi-page PDF for 160 findings");
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Docker validation was not executed"));
            assertTrue(text.contains("Page " + doc.getNumberOfPages() + " of " + doc.getNumberOfPages()));
        }
    }

    @Test
    void shouldSanitizeDownloadFilenameAgainstPathTraversal() {
        String filename = generator.buildSafeFilename("../../etc/passwd?foo=bar");
        assertFalse(filename.contains("/"));
        assertFalse(filename.contains("\\"));
        assertFalse(filename.contains("?"));
        assertTrue(filename.startsWith("upgradeguard-report-"));
        assertTrue(filename.endsWith(".pdf"));
    }

    @Test
    void shouldEnforceOwnershipAndRejectFailedAnalysisInController() throws Exception {
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        AuthenticatedUser userA = new AuthenticatedUser(ownerA, "a@upgradeguard.dev", "h", "A", "USER", true);
        AuthenticatedUser userB = new AuthenticatedUser(ownerB, "b@upgradeguard.dev", "h", "B", "USER", true);

        AnalysisPersistenceService persistence = mock(AnalysisPersistenceService.class);
        when(persistence.getByAnalysisIdForOwner(ownerA, "an-ok"))
                .thenReturn(richAnalysis("an-ok", "https://github.com/org/repo", AnalysisOverallStatus.COMPLETED));
        when(persistence.getFindingsForOwner(ownerA, "an-ok", null, null, null, null))
                .thenReturn(List.of());
        when(persistence.getByAnalysisIdForOwner(ownerB, "an-ok"))
                .thenThrow(new AnalysisNotFoundException("an-ok"));
        when(persistence.getByAnalysisIdForOwner(ownerA, "an-failed"))
                .thenReturn(richAnalysis("an-failed", "https://github.com/org/repo", AnalysisOverallStatus.FAILED));

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new AnalysisPdfReportController(persistence, generator))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userA, null, userA.getAuthorities()));
        try {
            mockMvc.perform(get("/api/v1/analyses/an-ok/report/pdf"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                    .andExpect(header().string("Content-Disposition",
                            "attachment; filename=\"upgradeguard-report-an-ok.pdf\""));

            mockMvc.perform(get("/api/analysis/an-failed/report/pdf"))
                    .andExpect(status().isBadRequest());
        } finally {
            SecurityContextHolder.clearContext();
        }

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userB, null, userB.getAuthorities()));
        try {
            mockMvc.perform(get("/api/v1/analyses/an-ok/report/pdf"))
                    .andExpect(status().isNotFound());
        } finally {
            SecurityContextHolder.clearContext();
        }

        // Unauthenticated request must return 401
        mockMvc.perform(get("/api/v1/analyses/an-ok/report/pdf"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldHandleEmptyReportUnsupportedUnicodeAndVeryLargeFindingTruncation() throws Exception {
        // 1. Minimal/empty report with unsupported Unicode, emoji surrogate pairs, CJK, and soft hyphen
        AnalysisResponse empty = new AnalysisResponse(
                "an-empty-\uD83D\uDE80-\u4E2D\u6587\u00AD",
                AnalysisOverallStatus.COMPLETED,
                null, List.of(), null, null, null, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of(), null, null
        );
        byte[] emptyPdf = generator.generatePdf(empty, List.of());
        try (PDDocument doc = Loader.loadPDF(emptyPdf)) {
            assertTrue(doc.getNumberOfPages() >= 1);
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("No upgrade proposals recorded."));
            assertTrue(text.contains("No relational impact findings were persisted"));
            assertTrue(text.contains("Docker validation was not executed"));
            // Emoji surrogate pair becomes single '?' rather than crashing or emitting garbage
            assertTrue(text.contains("an-empty-?-??"));
        }

        // 2. Very large report exceeding MAX_LIST_ITEMS (200) must truncate cleanly with notice
        List<ImpactFindingDto> hugeFindings = new ArrayList<>();
        for (int i = 0; i < 215; i++) {
            hugeFindings.add(new ImpactFindingDto(
                    UUID.randomUUID(), UUID.randomUUID(), "pom.xml", "ctx-1",
                    "GRAPH_CHANGE", "VERSION_CHANGED", "MEDIUM", "HIGH", "FULL",
                    "SHA-256", String.format("%064x", i), "Finding item #" + i, "[]"
            ));
        }
        // Include a null entry to verify malformed data tolerance
        hugeFindings.add(null);

        byte[] largePdf = generator.generatePdf(
                richAnalysis("an-huge", "https://github.com/org/repo", AnalysisOverallStatus.COMPLETED),
                hugeFindings
        );
        try (PDDocument doc = Loader.loadPDF(largePdf)) {
            assertTrue(doc.getNumberOfPages() >= 4);
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("truncated 16 additional persisted finding(s)."));
        }
    }

    private AnalysisResponse richAnalysis(String id, String repoUrl, AnalysisOverallStatus status) {
        GraphComparisonResponse cmp = new GraphComparisonResponse(
                new ProjectInfoResponse(repoUrl, "abc123def"),
                "SIMULATED",
                new GraphComparisonSummaryResponse(1, 0, 1, 1, 1, 0, 1, 2, 1, 0, 0, 0, 0),
                List.of(), List.of(), List.of(), null
        );
        AppliedUpgradeResponse upg = new AppliedUpgradeResponse(
                "com.example", "lib", "2.0.0",
                UpgradeApplicationStatus.APPLIED, "1.0.0", "2.0.0",
                VersionControlSource.DIRECT_DEPENDENCY,
                "pom.xml", null, null, "Updated", List.of()
        );
        ApiCompatibilityFinding apiFinding = new ApiCompatibilityFinding(
                "api-1", ApiFindingType.METHOD_REMOVED, "com.example", "lib", "1.0.0", "2.0.0",
                "com.example.Client", "oldMethod(1 args)", "src/main/java/App.java", 42,
                CompatibilityStatus.CONFIRMED_BREAKING_CHANGE, ConfidenceLevel.HIGH,
                "Method removed in upgraded JAR.", List.of("hierarchyComplete=true"), "a".repeat(64)
        );
        ApiCompatibilityAnalysisResult api = new ApiCompatibilityAnalysisResult(
                "COMPLETED", 1, 5, List.of(apiFinding), 1, 0, 3, 0, 0, List.of()
        );
        ValidationResponse val = new ValidationResponse(
                new ProjectInfoResponse(repoUrl, "abc123def"), "COMPLETED",
                new ValidationSummaryResponse(1, 1, 1, 0, 0, 0, 0, 0, 0),
                List.of(), List.of(), List.of(), null
        );
        UpgradeRiskAssessment risk = new UpgradeRiskAssessment(
                new ProjectInfoResponse(repoUrl, "abc123def"),
                RiskCategory.HIGH, 55, ConfidenceLevel.HIGH,
                1, 1, 0, 1,
                List.of(new RiskScoreFactor("API_CONFIRMED_BREAKING_CHANGE", 1, 30, 60, 30, "1 confirmed break")),
                List.of("Docker passed"), List.of("1 confirmed API break"), List.of("None"),
                List.of(), List.of(), List.of(), "High risk due to removed API method.", null
        );
        return new AnalysisResponse(
                id, status, new ProjectInfoResponse(repoUrl, "abc123def"),
                List.of(upg), new BuildContextSummaryResponse(1, 32, false, List.of("ctx-1")),
                cmp, null, null, val, risk,
                risk.positiveEvidence(), risk.negativeEvidence(), risk.unverifiedAreas(),
                List.of(new StageExecutionRecord("RISK_ASSESSMENT", AnalysisStageStatus.SUCCEEDED, 12, "Done")),
                List.of(new DiagnosticResponse("pom.xml", "INFO", "Baseline resolved")),
                AnalysisResponse.DEFAULT_COMPATIBILITY_NOTE,
                api
        );
    }
}
