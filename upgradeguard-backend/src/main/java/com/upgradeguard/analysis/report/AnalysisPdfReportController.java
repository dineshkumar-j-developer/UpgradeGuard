package com.upgradeguard.analysis.report;

import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService.ImpactFindingDto;
import com.upgradeguard.security.AuthenticatedUser;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Owner-scoped PDF report download endpoints backed by persisted analysis results
 * and persisted impact findings (never re-runs analysis).
 */
@RestController
public class AnalysisPdfReportController {

    private final AnalysisPersistenceService persistenceService;
    private final AnalysisPdfReportGenerator reportGenerator;

    public AnalysisPdfReportController(
            AnalysisPersistenceService persistenceService,
            AnalysisPdfReportGenerator reportGenerator
    ) {
        this.persistenceService = persistenceService;
        this.reportGenerator = reportGenerator;
    }

    @GetMapping({
            "/api/analysis/{analysisId}/report/pdf",
            "/api/v1/analyses/{analysisId}/report/pdf"
    })
    public ResponseEntity<byte[]> downloadPdfReport(
            @PathVariable String analysisId
    ) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser user)) {
            return ResponseEntity.status(401).build();
        }
        AnalysisResponse analysis = persistenceService.getByAnalysisIdForOwner(user.id(), analysisId);
        if (analysis.overallStatus() == AnalysisOverallStatus.FAILED) {
            throw new IllegalArgumentException(
                    "PDF report generation is not available for FAILED analysis " + analysisId + "."
            );
        }
        List<ImpactFindingDto> findings = persistenceService.getFindingsForOwner(
                user.id(), analysisId, null, null, null, null
        );

        byte[] pdfBytes = reportGenerator.generatePdf(analysis, findings);
        String filename = reportGenerator.buildSafeFilename(analysis.analysisId());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        headers.setContentLength(pdfBytes.length);

        return ResponseEntity.ok().headers(headers).body(pdfBytes);
    }
}
