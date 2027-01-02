package com.upgradeguard.analysis.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.analysis.dto.AnalysisOverallStatus;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.dto.BuildContextSummaryResponse;
import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.service.AnalysisOrchestrationService;
import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.dependency.dto.ProjectInfoResponse;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import com.upgradeguard.validation.dto.ValidationRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalysisJobServiceTest {

    @Mock
    private AnalysisJobRepository jobRepository;

    @Mock
    private AnalysisOrchestrationService orchestrationService;

    @Mock
    private AnalysisPersistenceService persistenceService;

    @Mock
    private DependencySnapshotRepository snapshotRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldSubmitQueuedJobSanitizeUrlAndEnforceOwnership() {
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        when(jobRepository.saveAndFlush(any(AnalysisJobEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AnalysisJobService service = createService();
        ValidationRequest req = sampleRequest("https://user:secret@github.com/org/repo");

        AnalysisJobResponse submitted = service.submitJob(ownerA, req);
        assertTrue(submitted.jobId().startsWith("job-"));
        assertEquals(AnalysisJobStatus.QUEUED, submitted.status());
        assertEquals(0, submitted.progressPercent());
        assertFalse(submitted.repositoryUrl().contains("secret"));

        AnalysisJobEntity stored = new AnalysisJobEntity(
                submitted.jobId(), ownerA, submitted.repositoryUrl(),
                null, null, null, "{}", 0, 3
        );
        when(jobRepository.findByJobIdAndOwnerUserId(submitted.jobId(), ownerA)).thenReturn(Optional.of(stored));
        when(jobRepository.findByJobIdAndOwnerUserId(submitted.jobId(), ownerB)).thenReturn(Optional.empty());

        assertEquals(submitted.jobId(), service.getJob(ownerA, submitted.jobId()).jobId());
        assertThrows(AnalysisNotFoundException.class, () -> service.getJob(ownerB, submitted.jobId()));
        assertThrows(AnalysisNotFoundException.class, () -> service.requestCancellation(ownerB, submitted.jobId()));
        assertThrows(AnalysisNotFoundException.class, () -> service.retryJob(ownerB, submitted.jobId()));
    }

    @Test
    void shouldCancelQueuedImmediatelyAndRequestCooperativeCancelForRunning() {
        UUID ownerId = UUID.randomUUID();
        when(jobRepository.saveAndFlush(any(AnalysisJobEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AnalysisJobEntity queued = new AnalysisJobEntity("job-q", ownerId, null, null, null, null, "{}", 0, 3);
        when(jobRepository.findByJobIdAndOwnerUserId("job-q", ownerId)).thenReturn(Optional.of(queued));

        AnalysisJobService service = createService();
        AnalysisJobResponse cancelled = service.requestCancellation(ownerId, "job-q");
        assertEquals(AnalysisJobStatus.CANCELLED, cancelled.status());
        assertNotNull(cancelled.cancelledAt());

        AnalysisJobEntity running = new AnalysisJobEntity("job-r", ownerId, null, null, null, null, "{}", 0, 3);
        running.markRunning("worker-1");
        when(jobRepository.findByJobIdAndOwnerUserId("job-r", ownerId)).thenReturn(Optional.of(running));

        AnalysisJobResponse cancelReq = service.requestCancellation(ownerId, "job-r");
        assertEquals(AnalysisJobStatus.CANCEL_REQUESTED, cancelReq.status());
        assertNotNull(cancelReq.cancelRequestedAt());
        assertNull(cancelReq.cancelledAt());

        // Cannot transition from terminal CANCELLED back to RUNNING
        assertThrows(IllegalStateException.class, () -> queued.markRunning("worker-2"));
    }

    @Test
    void shouldClaimExecuteTrackProgressAndCompleteJob() throws Exception {
        UUID ownerId = UUID.randomUUID();
        String payload = objectMapper.writeValueAsString(sampleRequest(null));
        AnalysisJobEntity job = new AnalysisJobEntity("job-exec", ownerId, null, null, null, null, payload, 0, 3);

        when(jobRepository.findQueuedForClaim(any(Pageable.class)))
                .thenReturn(List.of(job))
                .thenReturn(List.of()); // second worker sees none
        when(jobRepository.findByJobId("job-exec")).thenReturn(Optional.of(job));
        when(jobRepository.saveAndFlush(any(AnalysisJobEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AnalysisResponse completedResp = new AnalysisResponse(
                "an-done-1", AnalysisOverallStatus.COMPLETED,
                new ProjectInfoResponse(null, null), List.of(),
                new BuildContextSummaryResponse(1, 32, false, List.of("ctx-1")),
                null, null, null, null, null, List.of(), List.of(), List.of(), List.of(), List.of(), null
        );
        when(orchestrationService.runAnalysis(any(ValidationRequest.class), eq(ownerId), any(AnalysisProgressListener.class)))
                .thenAnswer(inv -> {
                    AnalysisProgressListener listener = inv.getArgument(2);
                    listener.onStage("GRAPH_COMPARISON", 45);
                    listener.onStage("RISK_ASSESSMENT", 92);
                    return completedResp;
                });

        AnalysisJobService service = createService();
        Optional<AnalysisJobEntity> claimed = service.claimNextJob("worker-A");
        assertTrue(claimed.isPresent());
        assertEquals(AnalysisJobStatus.RUNNING, claimed.get().getStatus());
        assertTrue(service.claimNextJob("worker-B").isEmpty());

        service.executeClaimedJob(claimed.get());
        assertEquals(AnalysisJobStatus.COMPLETED, job.getStatus());
        assertEquals("an-done-1", job.getAnalysisId());
        assertEquals(100, job.getProgressPercent());
        assertNotNull(job.getCompletedAt());
    }

    @Test
    void shouldSanitizeWorkerFailureAndSupportEligibleRetryOnly() throws Exception {
        UUID ownerId = UUID.randomUUID();
        String payload = objectMapper.writeValueAsString(sampleRequest(null));
        AnalysisJobEntity job = new AnalysisJobEntity("job-fail", ownerId, null, null, null, null, payload, 0, 2);
        job.markRunning("worker-1");

        when(jobRepository.findByJobId("job-fail")).thenReturn(Optional.of(job));
        when(jobRepository.findByJobIdAndOwnerUserId("job-fail", ownerId)).thenReturn(Optional.of(job));
        when(jobRepository.saveAndFlush(any(AnalysisJobEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orchestrationService.runAnalysis(any(), eq(ownerId), any()))
                .thenThrow(new RuntimeException("Failed connecting to https://tok:secret@example.com/repo"));

        AnalysisJobService service = createService();
        service.executeClaimedJob(job);

        assertEquals(AnalysisJobStatus.FAILED, job.getStatus());
        assertEquals("EXECUTION_ERROR", job.getFailureCategory());
        assertFalse(job.getFailureMessage().contains("secret"));

        AnalysisJobResponse retried = service.retryJob(ownerId, "job-fail");
        assertNotEquals("job-fail", retried.jobId());
        assertEquals("job-fail", retried.parentJobId());
        assertEquals(1, retried.retryCount());
        assertEquals(AnalysisJobStatus.QUEUED, retried.status());

        // Permanent INVALID_REQUEST failure cannot be retried.
        AnalysisJobEntity invalidJob = new AnalysisJobEntity("job-inv", ownerId, null, null, null, null, payload, 0, 2);
        invalidJob.markFailed("INVALID_REQUEST", "Bad POM");
        when(jobRepository.findByJobIdAndOwnerUserId("job-inv", ownerId)).thenReturn(Optional.of(invalidJob));
        assertThrows(IllegalStateException.class, () -> service.retryJob(ownerId, "job-inv"));

        // Max-retry exhausted job cannot be retried.
        AnalysisJobEntity maxedJob = new AnalysisJobEntity("job-max", ownerId, null, null, null, null, payload, 2, 2);
        maxedJob.markFailed("EXECUTION_ERROR", "boom");
        when(jobRepository.findByJobIdAndOwnerUserId("job-max", ownerId)).thenReturn(Optional.of(maxedJob));
        assertThrows(IllegalStateException.class, () -> service.retryJob(ownerId, "job-max"));
    }

    @Test
    void shouldRecoverStaleRunningAndCancelRequestedJobs() {
        UUID ownerId = UUID.randomUUID();
        AnalysisJobEntity staleRunning = new AnalysisJobEntity("job-s1", ownerId, null, null, null, null, "{}", 0, 2);
        staleRunning.markRunning("dead-worker");

        AnalysisJobEntity staleCancel = new AnalysisJobEntity("job-s2", ownerId, null, null, null, null, "{}", 0, 2);
        staleCancel.markRunning("dead-worker");
        staleCancel.requestCancellation();

        AnalysisJobEntity staleMaxed = new AnalysisJobEntity("job-s3", ownerId, null, null, null, null, "{}", 2, 2);
        staleMaxed.markRunning("dead-worker");

        when(jobRepository.findStaleActiveJobs(any())).thenReturn(List.of(staleRunning, staleCancel, staleMaxed));

        AnalysisJobService service = createService();
        int count = service.recoverStaleJobs(Duration.ofSeconds(120));

        assertEquals(3, count);
        assertEquals(AnalysisJobStatus.QUEUED, staleRunning.getStatus());
        assertEquals(1, staleRunning.getRetryCount());
        assertEquals("WORKER_INTERRUPTED", staleRunning.getFailureCategory());

        assertEquals(AnalysisJobStatus.CANCELLED, staleCancel.getStatus());
        assertEquals(AnalysisJobStatus.FAILED, staleMaxed.getStatus());
        assertEquals("WORKER_INTERRUPTED", staleMaxed.getFailureCategory());
    }

    @Test
    void shouldRejectResultRetrievalBeforeCompletionAndPreventCancellationOfTerminalJobs() {
        UUID ownerId = UUID.randomUUID();
        AnalysisJobEntity running = new AnalysisJobEntity("job-run-res", ownerId, null, null, null, null, "{}", 0, 3);
        running.markRunning("worker-1");
        when(jobRepository.findByJobIdAndOwnerUserId("job-run-res", ownerId)).thenReturn(Optional.of(running));

        AnalysisJobEntity completed = new AnalysisJobEntity("job-done-c", ownerId, null, null, null, null, "{}", 0, 3);
        completed.markRunning("worker-1");
        completed.markCompleted("an-complete");
        when(jobRepository.findByJobIdAndOwnerUserId("job-done-c", ownerId)).thenReturn(Optional.of(completed));

        AnalysisJobService service = createService();
        assertThrows(IllegalStateException.class, () -> service.getJobResult(ownerId, "job-run-res"));
        assertThrows(IllegalStateException.class, () -> service.requestCancellation(ownerId, "job-done-c"));
    }

    @Test
    void shouldConfirmCancellationDuringExecutionWithoutCompletingJob() throws Exception {
        UUID ownerId = UUID.randomUUID();
        String payload = objectMapper.writeValueAsString(sampleRequest(null));
        AnalysisJobEntity job = new AnalysisJobEntity("job-cancel-mid", ownerId, null, null, null, null, payload, 0, 3);
        job.markRunning("worker-1");
        job.requestCancellation();

        when(jobRepository.findByJobId("job-cancel-mid")).thenReturn(Optional.of(job));
        when(jobRepository.saveAndFlush(any(AnalysisJobEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AnalysisJobService service = createService();
        service.executeClaimedJob(job);

        assertEquals(AnalysisJobStatus.CANCELLED, job.getStatus());
        assertNotNull(job.getCancelledAt());
        assertNull(job.getAnalysisId());
    }

    private AnalysisJobService createService() {
        return new AnalysisJobService(jobRepository, orchestrationService, persistenceService, snapshotRepository, objectMapper);
    }

    private ValidationRequest sampleRequest(String repoUrl) {
        return new ValidationRequest(
                repoUrl,
                List.of(new BuildFileInput("pom.xml", "<project/>")),
                List.of(new UpgradeProposalInput("com.example", "lib", "2.0", null, null, null, null)),
                null, null, null, null, null, null,
                true, null, 5, null, null
        );
    }
}
