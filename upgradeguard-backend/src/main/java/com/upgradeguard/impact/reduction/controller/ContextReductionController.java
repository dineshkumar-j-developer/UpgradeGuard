package com.upgradeguard.impact.reduction.controller;

import com.upgradeguard.impact.reduction.dto.ContextReductionResponse;
import com.upgradeguard.impact.reduction.service.ContextReductionService;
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
public class ContextReductionController {

    private final ContextReductionService contextReductionService;

    public ContextReductionController(ContextReductionService contextReductionService) {
        this.contextReductionService = contextReductionService;
    }

    @PostMapping("/reduce")
    public ResponseEntity<ContextReductionResponse> reduce(
            @Valid @RequestBody UpgradeSimulationRequest request
    ) throws IOException, InterruptedException {
        ContextReductionResponse response = contextReductionService.simulateAndReduce(request);
        return ResponseEntity.ok(response);
    }
}
