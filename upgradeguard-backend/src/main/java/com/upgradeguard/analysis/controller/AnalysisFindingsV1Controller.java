package com.upgradeguard.analysis.controller;

import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService.ImpactFindingDto;
import com.upgradeguard.security.AuthenticatedUser;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Authenticated v1 endpoint exposing persisted impact findings (GRAPH_CHANGE,
 * API_COMPATIBILITY, SOURCE_USAGE) for an owned analysis run.
 */
@RestController
@RequestMapping("/api/v1/analyses/{analysisId}/findings")
public class AnalysisFindingsV1Controller {

    private final AnalysisPersistenceService analysisPersistenceService;

    public AnalysisFindingsV1Controller(AnalysisPersistenceService analysisPersistenceService) {
        this.analysisPersistenceService = analysisPersistenceService;
    }

    @GetMapping
    public ResponseEntity<ApiEnvelope<List<ImpactFindingDto>>> getFindings(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String analysisId,
            @RequestParam(required = false) String dimension,
            @RequestParam(required = false) String riskCategory,
            @RequestParam(required = false) String findingCode,
            @RequestParam(required = false) String confidenceLevel
    ) {
        List<ImpactFindingDto> findings = analysisPersistenceService.getFindingsForOwner(
                user.id(),
                analysisId,
                dimension,
                riskCategory,
                findingCode,
                confidenceLevel
        );
        return ResponseEntity.ok(ApiEnvelope.of(findings));
    }
}
