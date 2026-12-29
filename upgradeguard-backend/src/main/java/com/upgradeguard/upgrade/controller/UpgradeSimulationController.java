package com.upgradeguard.upgrade.controller;

import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import com.upgradeguard.upgrade.dto.UpgradeSimulationResponse;
import com.upgradeguard.upgrade.service.UpgradeSimulationService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/upgrades")
public class UpgradeSimulationController {

    private final UpgradeSimulationService upgradeSimulationService;

    public UpgradeSimulationController(UpgradeSimulationService upgradeSimulationService) {
        this.upgradeSimulationService = upgradeSimulationService;
    }

    @PostMapping("/simulate")
    public ResponseEntity<UpgradeSimulationResponse> simulate(
            @Valid @RequestBody UpgradeSimulationRequest request
    ) throws IOException, InterruptedException {
        UpgradeSimulationResponse response = upgradeSimulationService.simulate(request);
        return ResponseEntity.ok(response);
    }
}
