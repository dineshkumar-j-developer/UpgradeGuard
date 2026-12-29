
package com.upgradeguard.dependency.controller;

import com.upgradeguard.dependency.discovery.DependencyDiscoveryResult;
import com.upgradeguard.dependency.discovery.*;
import com.upgradeguard.dependency.dto.BuildContextGenerationResponse;
import com.upgradeguard.dependency.dto.BuildContextRequest;
import com.upgradeguard.dependency.dto.DependencyGraphRequest;
import com.upgradeguard.dependency.dto.DependencyGraphResponse;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/dependencies")
public class DependencyDiscoveryController {

    private final DependencyDiscoveryService dependencyDiscoveryService;
    private final DependencyContextGraphApiService contextGraphApiService;

    public DependencyDiscoveryController(
            DependencyDiscoveryService dependencyDiscoveryService
    ) {
        this(dependencyDiscoveryService, null);
    }

    @Autowired
    public DependencyDiscoveryController(
            DependencyDiscoveryService dependencyDiscoveryService,
            DependencyContextGraphApiService contextGraphApiService
    ) {
        this.dependencyDiscoveryService = dependencyDiscoveryService;
        this.contextGraphApiService = contextGraphApiService;
    }

    @GetMapping("/discover")
    public ResponseEntity<List<DetectedDependencyFile>> discover(
            @RequestParam String repositoryUrl
    ) throws IOException, InterruptedException {

        List<DetectedDependencyFile> detectedFiles =
                dependencyDiscoveryService.discover(repositoryUrl);

        return ResponseEntity.ok(detectedFiles);
    }
    @GetMapping("/discover/contents")
    public ResponseEntity<List<BuildFileContent>> discoverBuildFileContents(
            @RequestParam String repositoryUrl
    ) throws IOException, InterruptedException {

        List<BuildFileContent> buildFiles =
                dependencyDiscoveryService.discoverBuildFiles(repositoryUrl);

        return ResponseEntity.ok(buildFiles);
    }
    @GetMapping("/parse")
    public ResponseEntity<DependencyDiscoveryResult> parseDependencies(
            @RequestParam String repositoryUrl
    ) throws IOException, InterruptedException {

        DependencyDiscoveryResult result =
                dependencyDiscoveryService.parseDependencies(repositoryUrl);

        return ResponseEntity.ok(result);
    }

    @GetMapping("/profiles")
    public ResponseEntity<List<MavenProfileDefinition>> discoverProfiles(
            @RequestParam String repositoryUrl
    ) throws IOException, InterruptedException {

        List<MavenProfileDefinition> profiles =
                dependencyDiscoveryService.discoverProfiles(repositoryUrl);

        return ResponseEntity.ok(profiles);
    }

    @PostMapping("/contexts")
    public ResponseEntity<BuildContextGenerationResponse> generateContexts(
            @Valid @RequestBody BuildContextRequest request
    ) throws IOException, InterruptedException {

        BuildContextGenerationResponse response =
                contextGraphApiService.generateContexts(request);

        return ResponseEntity.ok(response);
    }

    @PostMapping("/graphs")
    public ResponseEntity<DependencyGraphResponse> resolveGraphs(
            @Valid @RequestBody DependencyGraphRequest request
    ) throws IOException, InterruptedException {

        DependencyGraphResponse response =
                contextGraphApiService.resolveGraphs(request);

        return ResponseEntity.ok(response);
    }
}
