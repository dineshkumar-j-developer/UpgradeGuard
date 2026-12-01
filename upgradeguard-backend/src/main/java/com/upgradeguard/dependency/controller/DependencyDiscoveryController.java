
package com.upgradeguard.dependency.controller;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.DependencyDeclaration;
import com.upgradeguard.dependency.discovery.DependencyDiscoveryService;
import com.upgradeguard.dependency.discovery.DetectedDependencyFile;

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
    public ResponseEntity<List<DependencyDeclaration>> parseDependencies(
            @RequestParam String repositoryUrl
    ) throws IOException, InterruptedException {

        List<DependencyDeclaration> dependencies =
                dependencyDiscoveryService.parseDependencies(repositoryUrl);

        return ResponseEntity.ok(dependencies);
    }
}
