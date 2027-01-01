package com.upgradeguard.analysis.controller;

import com.upgradeguard.analysis.dto.AnalysisHistoryPageResponse;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.service.AnalysisOrchestrationService;
import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.impact.persistence.ImpactFindingPersistenceService.ImpactFindingDto;
import com.upgradeguard.security.AuthenticatedUser;
import com.upgradeguard.validation.dto.ValidationRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/analysis")
public class AnalysisController {

    private final AnalysisOrchestrationService analysisOrchestrationService;
    private final AnalysisPersistenceService analysisPersistenceService;

    public AnalysisController(AnalysisOrchestrationService analysisOrchestrationService) {
        this(analysisOrchestrationService, null);
    }

    @Autowired
    public AnalysisController(
            AnalysisOrchestrationService analysisOrchestrationService,
            AnalysisPersistenceService analysisPersistenceService
    ) {
        this.analysisOrchestrationService = analysisOrchestrationService;
        this.analysisPersistenceService = analysisPersistenceService;
    }

    @PostMapping("/run")
    public ResponseEntity<AnalysisResponse> runAnalysis(
            @Valid @RequestBody ValidationRequest request
    ) throws IOException, InterruptedException {
        AuthenticatedUser user = currentUserOrNull();
        if (user != null) {
            return ResponseEntity.ok(analysisOrchestrationService.runAnalysis(request, user.id()));
        }
        return ResponseEntity.ok(analysisOrchestrationService.runAnalysis(request));
    }

    @GetMapping
    public ResponseEntity<AnalysisHistoryPageResponse> listAnalyses(
            @RequestParam(required = false) String repositoryUrl,
            @RequestParam(required = false) String riskCategory,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant toDate,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String direction
    ) {
        AuthenticatedUser user = currentUserOrNull();
        if (user != null) {
            return ResponseEntity.ok(analysisPersistenceService.findHistoryForOwner(
                    user.id(), repositoryUrl, riskCategory, fromDate, toDate, page, size, sortBy, direction
            ));
        }
        return ResponseEntity.ok(analysisPersistenceService.findHistory(
                repositoryUrl, riskCategory, fromDate, toDate, page, size, sortBy, direction
        ));
    }

    @GetMapping("/{analysisId}")
    public ResponseEntity<AnalysisResponse> getAnalysis(
            @PathVariable String analysisId
    ) {
        AuthenticatedUser user = currentUserOrNull();
        if (user != null) {
            return ResponseEntity.ok(analysisPersistenceService.getByAnalysisIdForOwner(user.id(), analysisId));
        }
        return ResponseEntity.ok(analysisPersistenceService.getByAnalysisId(analysisId));
    }

    @GetMapping("/{analysisId}/findings")
    public ResponseEntity<List<ImpactFindingDto>> getAnalysisFindings(
            @PathVariable String analysisId,
            @RequestParam(required = false) String dimension,
            @RequestParam(required = false) String riskCategory,
            @RequestParam(required = false) String findingCode,
            @RequestParam(required = false) String confidenceLevel
    ) {
        AuthenticatedUser user = currentUserOrNull();
        if (user == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(analysisPersistenceService.getFindingsForOwner(
                user.id(), analysisId, dimension, riskCategory, findingCode, confidenceLevel
        ));
    }

    @DeleteMapping("/{analysisId}")
    public ResponseEntity<Void> deleteAnalysis(
            @PathVariable String analysisId
    ) {
        AuthenticatedUser user = currentUserOrNull();
        if (user != null) {
            analysisPersistenceService.deleteByAnalysisIdForOwner(user.id(), analysisId);
        } else {
            analysisPersistenceService.deleteByAnalysisId(analysisId);
        }
        return ResponseEntity.noContent().build();
    }

    private static AuthenticatedUser currentUserOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        return null;
    }
}
