package com.upgradeguard.analysis.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.analysis.service.AnalysisOrchestrationService;
import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalysisJobWorkerRejectionTest {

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
    void workerRejectionReleasesOnlyClaimedJobAndNeverCallsRecoverStaleJobsWithZeroDuration() {
        AnalysisJobService jobService = mock(AnalysisJobService.class);
        AnalysisJobWorker worker = new AnalysisJobWorker(jobService, false, 1, 1, 2000, 120);
        String workerId = worker.getWorkerId();

        AnalysisJobEntity claimedJob = new AnalysisJobEntity(
                "job-rej-1", UUID.randomUUID(), null, null, null, null, "{}", 0, 3
        );
        claimedJob.markRunning(workerId);

        ThreadPoolExecutor rejectingPool = new ThreadPoolExecutor(
                1, 1, 60L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1)
        ) {
            @Override
            public void execute(Runnable command) {
                throw new RejectedExecutionException("Simulated pool saturation");
            }
        };
        worker.setExecutionPool(rejectingPool);

        when(jobService.recoverStaleJobs(Duration.ofSeconds(120))).thenReturn(0);
        when(jobService.claimNextJob(workerId)).thenReturn(Optional.of(claimedJob));
        when(jobService.releaseRejectedJob("job-rej-1", workerId)).thenReturn(true);

        worker.pollOnce();

        verify(jobService).releaseRejectedJob("job-rej-1", workerId);
        verify(jobService, never()).recoverStaleJobs(Duration.ZERO);
        verify(jobService).recoverStaleJobs(Duration.ofSeconds(120));
        rejectingPool.shutdownNow();
    }

    @Test
    void releaseRejectedJobRequeuesOwnedRunningJobWithoutConsumingRetry() {
        UUID ownerId = UUID.randomUUID();
        AnalysisJobEntity job = new AnalysisJobEntity("job-r1", ownerId, null, null, null, null, "{}", 1, 3);
        job.markRunning("worker-B");

        when(jobRepository.findByJobIdForUpdate("job-r1")).thenReturn(Optional.of(job));
        when(jobRepository.saveAndFlush(any(AnalysisJobEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AnalysisJobService service = createService();
        boolean released = service.releaseRejectedJob("job-r1", "worker-B");

        assertTrue(released);
        assertEquals(AnalysisJobStatus.QUEUED, job.getStatus());
        assertNull(job.getWorkerId());
        assertEquals("QUEUED", job.getCurrentStage());
        assertEquals(0, job.getProgressPercent());
        assertEquals(1, job.getRetryCount());
        assertNull(job.getFailureCategory());
    }

    @Test
    void releaseRejectedJobDoesNotOverwriteOtherWorkerOrCompletedState() {
        UUID ownerId = UUID.randomUUID();

        // Job claimed by worker-A must not be released by worker-B.
        AnalysisJobEntity ownedByA = new AnalysisJobEntity("job-a", ownerId, null, null, null, null, "{}", 0, 3);
        ownedByA.markRunning("worker-A");
        Instant heartbeatA = ownedByA.getLastHeartbeatAt();
        when(jobRepository.findByJobIdForUpdate("job-a")).thenReturn(Optional.of(ownedByA));

        AnalysisJobService service = createService();
        assertFalse(service.releaseRejectedJob("job-a", "worker-B"));
        assertEquals(AnalysisJobStatus.RUNNING, ownedByA.getStatus());
        assertEquals("worker-A", ownedByA.getWorkerId());
        assertEquals(heartbeatA, ownedByA.getLastHeartbeatAt());

        // Completed job must never be reset to QUEUED.
        AnalysisJobEntity completed = new AnalysisJobEntity("job-done", ownerId, null, null, null, null, "{}", 0, 3);
        completed.markRunning("worker-B");
        completed.markCompleted("an-1");
        when(jobRepository.findByJobIdForUpdate("job-done")).thenReturn(Optional.of(completed));

        assertFalse(service.releaseRejectedJob("job-done", "worker-B"));
        assertEquals(AnalysisJobStatus.COMPLETED, completed.getStatus());
        assertEquals("an-1", completed.getAnalysisId());
        verify(jobRepository, never()).saveAndFlush(any(AnalysisJobEntity.class));
    }

    @Test
    void releaseRejectedJobHonorsCancelRequestedWithoutResurrectingJob() {
        UUID ownerId = UUID.randomUUID();
        AnalysisJobEntity cancelReq = new AnalysisJobEntity("job-c1", ownerId, null, null, null, null, "{}", 0, 3);
        cancelReq.markRunning("worker-B");
        cancelReq.requestCancellation();

        when(jobRepository.findByJobIdForUpdate("job-c1")).thenReturn(Optional.of(cancelReq));
        when(jobRepository.saveAndFlush(any(AnalysisJobEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        AnalysisJobService service = createService();
        boolean released = service.releaseRejectedJob("job-c1", "worker-B");

        assertFalse(released);
        assertEquals(AnalysisJobStatus.CANCELLED, cancelReq.getStatus());
        assertEquals("CANCELLED", cancelReq.getCurrentStage());
    }

    @Test
    void recoverStaleJobsRejectsZeroAndNegativeLeaseDuration() {
        AnalysisJobService service = createService();
        assertThrows(IllegalArgumentException.class, () -> service.recoverStaleJobs(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> service.recoverStaleJobs(Duration.ofSeconds(-5)));
        assertThrows(IllegalArgumentException.class, () -> service.recoverStaleJobs(null));
    }

    private AnalysisJobService createService() {
        return new AnalysisJobService(jobRepository, orchestrationService, persistenceService, snapshotRepository, objectMapper);
    }
}
