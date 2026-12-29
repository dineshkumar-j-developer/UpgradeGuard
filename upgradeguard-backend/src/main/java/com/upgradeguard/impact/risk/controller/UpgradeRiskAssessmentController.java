package com.upgradeguard.impact.risk.controller;

import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.impact.risk.service.UpgradeRiskAssessmentOrchestrationService;
import com.upgradeguard.validation.dto.ValidationRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/risk")
public class UpgradeRiskAssessmentController {

    private final UpgradeRiskAssessmentOrchestrationService orchestrationService;

    public UpgradeRiskAssessmentController(
            UpgradeRiskAssessmentOrchestrationService orchestrationService
    ) {
        this.orchestrationService = orchestrationService;
    }

    @PostMapping("/assess")
    public ResponseEntity<UpgradeRiskAssessment> assess(
            @Valid @RequestBody ValidationRequest request
    ) throws IOException, InterruptedException {
        return ResponseEntity.ok(orchestrationService.assess(request));
    }
}
