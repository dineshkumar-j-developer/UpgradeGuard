package com.upgradeguard.dependency.controller;

import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.dependency.persistence.DependencyGraphV1Service;
import com.upgradeguard.dependency.persistence.DependencyGraphV1Service.DependencyDiffResponseDto;
import com.upgradeguard.dependency.persistence.DependencyGraphV1Service.DependencyGraphResponseDto;
import com.upgradeguard.dependency.persistence.DependencyGraphV1Service.PagedResult;
import com.upgradeguard.security.AuthenticatedUser;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/analyses/{analysisId}")
public class DependencyGraphV1Controller {

    private final DependencyGraphV1Service graphService;

    public DependencyGraphV1Controller(DependencyGraphV1Service graphService) {
        this.graphService = graphService;
    }

    @GetMapping("/dependencies")
    public ResponseEntity<ApiEnvelope<DependencyGraphResponseDto>> getDependencies(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID analysisId,
            @RequestParam(required = false) String module,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        PagedResult<DependencyGraphResponseDto> result =
                graphService.getDependencies(user.id(), analysisId, module, page, size);
        return ResponseEntity.ok(ApiEnvelope.of(result.data(), result.pagination()));
    }

    @GetMapping("/diff")
    public ResponseEntity<ApiEnvelope<DependencyDiffResponseDto>> getDiff(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID analysisId,
            @RequestParam UUID compareTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        PagedResult<DependencyDiffResponseDto> result =
                graphService.compareSnapshots(user.id(), analysisId, compareTo, page, size);
        return ResponseEntity.ok(ApiEnvelope.of(result.data(), result.pagination()));
    }
}
