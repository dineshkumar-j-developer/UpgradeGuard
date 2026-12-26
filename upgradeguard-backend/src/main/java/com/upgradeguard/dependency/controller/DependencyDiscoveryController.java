
package com.upgradeguard.dependency.controller;

import com.upgradeguard.dependency.discovery.DependencyDiscoveryResult;
import com.upgradeguard.dependency.discovery.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/dependencies")
public class DependencyDiscoveryController {

    private final DependencyDiscoveryService dependencyDiscoveryService;

    public DependencyDiscoveryController(
            DependencyDiscoveryService dependencyDiscoveryService
    ) {
        this.dependencyDiscoveryService = dependencyDiscoveryService;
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
}
