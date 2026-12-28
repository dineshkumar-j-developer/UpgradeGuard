package com.upgradeguard.impact.comparison.controller;

import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.service.GraphComparisonService;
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
public class GraphComparisonController {

    private final GraphComparisonService graphComparisonService;

    public GraphComparisonController(GraphComparisonService graphComparisonService) {
        this.graphComparisonService = graphComparisonService;
    }

    @PostMapping("/compare")
    public ResponseEntity<GraphComparisonResponse> compare(
            @Valid @RequestBody UpgradeSimulationRequest request
    ) throws IOException, InterruptedException {
        GraphComparisonResponse response = graphComparisonService.simulateAndCompare(request);
        return ResponseEntity.ok(response);
    }
}
