package com.upgradeguard.impact.signature.controller;

import com.upgradeguard.impact.signature.dto.ImpactSignatureResponse;
import com.upgradeguard.impact.signature.service.ImpactSignatureService;
import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/impact")
public class ImpactSignatureController {

    private final ImpactSignatureService impactSignatureService;

    public ImpactSignatureController(ImpactSignatureService impactSignatureService) {
        this.impactSignatureService = impactSignatureService;
    }

    @PostMapping("/signatures")
    public ResponseEntity<ImpactSignatureResponse> generateSignatures(
            @Valid @RequestBody UpgradeSimulationRequest request
    ) throws IOException, InterruptedException {
        ImpactSignatureResponse response = impactSignatureService.simulateAndGenerate(request);
        return ResponseEntity.ok(response);
    }
}
