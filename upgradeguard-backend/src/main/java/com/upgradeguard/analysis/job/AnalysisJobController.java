package com.upgradeguard.analysis.job;

import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.common.response.ApiEnvelope;
import com.upgradeguard.security.AuthenticatedUser;
import com.upgradeguard.validation.dto.ValidationRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated, owner-scoped background analysis job management API.
 */
@RestController
@RequestMapping("/api/v1/analysis/jobs")
public class AnalysisJobController {

    private final AnalysisJobService jobService;

    public AnalysisJobController(AnalysisJobService jobService) {
        this.jobService = jobService;
    }

    @PostMapping
    public ResponseEntity<ApiEnvelope<AnalysisJobResponse>> submitJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody ValidationRequest request
    ) {
        AnalysisJobResponse created = jobService.submitJob(user.id(), request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiEnvelope.of(created));
    }

    @GetMapping
    public ResponseEntity<ApiEnvelope<AnalysisJobPageResponse>> listJobs(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(jobService.listJobs(user.id(), page, size)));
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<ApiEnvelope<AnalysisJobResponse>> getJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String jobId
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(jobService.getJob(user.id(), jobId)));
    }

    @GetMapping("/{jobId}/result")
    public ResponseEntity<ApiEnvelope<AnalysisResponse>> getJobResult(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String jobId
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(jobService.getJobResult(user.id(), jobId)));
    }

    @PostMapping("/{jobId}/cancel")
    public ResponseEntity<ApiEnvelope<AnalysisJobResponse>> cancelJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String jobId
    ) {
        return ResponseEntity.ok(ApiEnvelope.of(jobService.requestCancellation(user.id(), jobId)));
    }

    @PostMapping("/{jobId}/retry")
    public ResponseEntity<ApiEnvelope<AnalysisJobResponse>> retryJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String jobId
    ) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiEnvelope.of(jobService.retryJob(user.id(), jobId)));
    }
}
