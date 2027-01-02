package com.upgradeguard.analysis.job;

import com.upgradeguard.identity.dto.AuthDtos.IssuedSession;
import com.upgradeguard.identity.dto.AuthDtos.RegisterRequest;
import com.upgradeguard.identity.service.AuthService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real PostgreSQL concurrency tests verifying PESSIMISTIC_WRITE job claiming,
 * zero duplicate claims across contending workers, stale-lease recovery, and
 * cooperative cancellation transitions.
 */
@Tag("integration")
@SpringBootTest
@ActiveProfiles("test")
class AnalysisJobConcurrencyIntegrationTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private AnalysisJobRepository jobRepository;

    @Autowired
    private AnalysisJobService jobService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void concurrentWorkersNeverClaimTheSameJobTwice() throws Exception {
        IssuedSession session = authService.register(
                new RegisterRequest("worker-test-" + UUID.randomUUID() + "@upgradeguard.dev",
                        "VeryStrongPassword!2026", "Worker Test"),
                "127.0.0.1"
        );
        UUID ownerId = session.response().user().id();

        int jobCount = 6;
        Set<String> createdJobIds = new HashSet<>();
        for (int i = 0; i < jobCount; i++) {
            String jid = "job-cc-" + UUID.randomUUID().toString().substring(0, 8);
            createdJobIds.add(jid);
            jobRepository.saveAndFlush(new AnalysisJobEntity(
                    jid, ownerId, "https://github.com/org/repo",
                    null, null, null, "{}", 0, 3
            ));
        }

        int workerCount = 4;
        CountDownLatch startGate = new CountDownLatch(1);
        List<String> allClaimed = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(workerCount);
        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int w = 0; w < workerCount; w++) {
                final String workerId = "worker-" + w;
                futures.add(pool.submit(() -> {
                    startGate.await();
                    while (true) {
                        Optional<AnalysisJobEntity> claimed = jobService.claimNextJob(workerId);
                        if (claimed.isEmpty()) {
                            break;
                        }
                        allClaimed.add(claimed.get().getJobId());
                    }
                    return null;
                }));
            }

            startGate.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        Set<String> uniqueClaimed = new HashSet<>(allClaimed);
        assertEquals(allClaimed.size(), uniqueClaimed.size(), "No job may be claimed by two workers");
        assertTrue(uniqueClaimed.containsAll(createdJobIds), "Every queued job should be claimed once");
    }

    @Test
    void staleRunningAndCancelRequestedJobsRecoverCleanlyInPostgres() {
        IssuedSession session = authService.register(
                new RegisterRequest("stale-test-" + UUID.randomUUID() + "@upgradeguard.dev",
                        "VeryStrongPassword!2026", "Stale Test"),
                "127.0.0.1"
        );
        UUID ownerId = session.response().user().id();

        String runningId = "job-st-r-" + UUID.randomUUID().toString().substring(0, 8);
        AnalysisJobEntity running = new AnalysisJobEntity(runningId, ownerId, null, null, null, null, "{}", 0, 2);
        running.markRunning("crashed-worker");
        jobRepository.saveAndFlush(running);

        String cancelId = "job-st-c-" + UUID.randomUUID().toString().substring(0, 8);
        AnalysisJobEntity cancelReq = new AnalysisJobEntity(cancelId, ownerId, null, null, null, null, "{}", 0, 2);
        cancelReq.markRunning("crashed-worker");
        cancelReq.requestCancellation();
        jobRepository.saveAndFlush(cancelReq);

        // Force expired heartbeat timestamps directly in PostgreSQL.
        Instant expired = Instant.now().minus(Duration.ofMinutes(10));
        jdbcTemplate.update(
                "UPDATE analysis_jobs SET last_heartbeat_at = ? WHERE job_id IN (?, ?)",
                java.sql.Timestamp.from(expired), runningId, cancelId
        );

        int recovered = jobService.recoverStaleJobs(Duration.ofSeconds(60));
        assertTrue(recovered >= 2);

        AnalysisJobEntity reloadedRunning = jobRepository.findByJobId(runningId).orElseThrow();
        assertEquals(AnalysisJobStatus.QUEUED, reloadedRunning.getStatus());
        assertEquals(1, reloadedRunning.getRetryCount());
        assertEquals("WORKER_INTERRUPTED", reloadedRunning.getFailureCategory());

        AnalysisJobEntity reloadedCancel = jobRepository.findByJobId(cancelId).orElseThrow();
        assertEquals(AnalysisJobStatus.CANCELLED, reloadedCancel.getStatus());
    }

    @Test
    void rejectionReleaseIsolatesHealthyRunningJobAndPreventsRetryBurn() {
        IssuedSession session = authService.register(
                new RegisterRequest("rej-iso-" + UUID.randomUUID() + "@upgradeguard.dev",
                        "VeryStrongPassword!2026", "Rejection Isolation"),
                "127.0.0.11"
        );
        UUID ownerId = session.response().user().id();

        String healthyId = "job-rej-h-" + UUID.randomUUID().toString().substring(0, 8);
        AnalysisJobEntity healthy = new AnalysisJobEntity(healthyId, ownerId, null, null, null, null, "{}", 0, 3);
        healthy.markRunning("worker-A");
        jobRepository.saveAndFlush(healthy);
        Instant healthyHeartbeat = jobRepository.findByJobId(healthyId).orElseThrow().getLastHeartbeatAt();

        String rejectedId = "job-rej-b-" + UUID.randomUUID().toString().substring(0, 8);
        AnalysisJobEntity rejected = new AnalysisJobEntity(rejectedId, ownerId, null, null, null, null, "{}", 0, 3);
        rejected.markRunning("worker-B");
        jobRepository.saveAndFlush(rejected);

        // Worker B's rejection releases only Worker B's job without consuming a retry.
        assertTrue(jobService.releaseRejectedJob(rejectedId, "worker-B"));

        AnalysisJobEntity reloadedRejected = jobRepository.findByJobId(rejectedId).orElseThrow();
        assertEquals(AnalysisJobStatus.QUEUED, reloadedRejected.getStatus());
        assertEquals(0, reloadedRejected.getRetryCount());
        assertEquals(null, reloadedRejected.getWorkerId());

        // Worker A's healthy job remains untouched with identical workerId and heartbeat.
        AnalysisJobEntity reloadedHealthy = jobRepository.findByJobId(healthyId).orElseThrow();
        assertEquals(AnalysisJobStatus.RUNNING, reloadedHealthy.getStatus());
        assertEquals("worker-A", reloadedHealthy.getWorkerId());
        assertEquals(healthyHeartbeat, reloadedHealthy.getLastHeartbeatAt());

        // Subsequent stale-lease recovery with positive duration leaves healthy job untouched.
        int recovered = jobService.recoverStaleJobs(Duration.ofMinutes(5));
        assertEquals(0, recovered);
        assertEquals(AnalysisJobStatus.RUNNING, jobRepository.findByJobId(healthyId).orElseThrow().getStatus());
    }

    @Test
    void concurrentRejectionAndCompletionNeverOverwritesCompletedOrCancelledState() throws Exception {
        IssuedSession session = authService.register(
                new RegisterRequest("rej-race-" + UUID.randomUUID() + "@upgradeguard.dev",
                        "VeryStrongPassword!2026", "Rejection Race"),
                "127.0.0.12"
        );
        UUID ownerId = session.response().user().id();

        String doneId = "job-race-d-" + UUID.randomUUID().toString().substring(0, 8);
        AnalysisJobEntity doneJob = new AnalysisJobEntity(doneId, ownerId, null, null, null, null, "{}", 0, 3);
        doneJob.markRunning("worker-A");
        doneJob.markCompleted("an-race-1");
        jobRepository.saveAndFlush(doneJob);

        String cancelId = "job-race-c-" + UUID.randomUUID().toString().substring(0, 8);
        AnalysisJobEntity cancelJob = new AnalysisJobEntity(cancelId, ownerId, null, null, null, null, "{}", 0, 3);
        cancelJob.markRunning("worker-B");
        cancelJob.requestCancellation();
        jobRepository.saveAndFlush(cancelJob);

        // Concurrent release attempt on completed job fails safely.
        assertEquals(false, jobService.releaseRejectedJob(doneId, "worker-A"));
        assertEquals(AnalysisJobStatus.COMPLETED, jobRepository.findByJobId(doneId).orElseThrow().getStatus());

        // Concurrent release attempt on CANCEL_REQUESTED honors cancellation and never requeues.
        assertEquals(false, jobService.releaseRejectedJob(cancelId, "worker-B"));
        assertEquals(AnalysisJobStatus.CANCELLED, jobRepository.findByJobId(cancelId).orElseThrow().getStatus());
    }

    @Test
    void multipleWorkersUnderRejectionSaturationNeverDuplicateOrStrandJobs() throws Exception {
        IssuedSession session = authService.register(
                new RegisterRequest("rej-sat-" + UUID.randomUUID() + "@upgradeguard.dev",
                        "VeryStrongPassword!2026", "Rejection Saturation"),
                "127.0.0.13"
        );
        UUID ownerId = session.response().user().id();

        int jobCount = 6;
        Set<String> jobIds = new HashSet<>();
        for (int i = 0; i < jobCount; i++) {
            String jid = "job-sat-" + UUID.randomUUID().toString().substring(0, 8);
            jobIds.add(jid);
            jobRepository.saveAndFlush(new AnalysisJobEntity(
                    jid, ownerId, null, null, null, null, "{}", 0, 3
            ));
        }

        // First wave: 3 workers claim and simulate executor rejection, releasing only their own claimed jobs.
        CountDownLatch wave1Gate = new CountDownLatch(1);
        ExecutorService wave1Pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int w = 0; w < 3; w++) {
                final String workerId = "sat-worker-" + w;
                futures.add(wave1Pool.submit(() -> {
                    wave1Gate.await();
                    Optional<AnalysisJobEntity> claimed = jobService.claimNextJob(workerId);
                    if (claimed.isPresent()) {
                        assertTrue(jobService.releaseRejectedJob(claimed.get().getJobId(), workerId));
                    }
                    return null;
                }));
            }
            wave1Gate.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            wave1Pool.shutdownNow();
        }

        // All jobs must still be QUEUED with retryCount == 0 (none stranded, none burned a retry).
        for (String jid : jobIds) {
            AnalysisJobEntity j = jobRepository.findByJobId(jid).orElseThrow();
            assertEquals(AnalysisJobStatus.QUEUED, j.getStatus());
            assertEquals(0, j.getRetryCount());
        }

        // Second wave: 4 workers claim all jobs with zero duplicates.
        CountDownLatch wave2Gate = new CountDownLatch(1);
        List<String> claimedInWave2 = Collections.synchronizedList(new ArrayList<>());
        ExecutorService wave2Pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int w = 0; w < 4; w++) {
                final String workerId = "ok-worker-" + w;
                futures.add(wave2Pool.submit(() -> {
                    wave2Gate.await();
                    while (true) {
                        Optional<AnalysisJobEntity> claimed = jobService.claimNextJob(workerId);
                        if (claimed.isEmpty()) {
                            break;
                        }
                        claimedInWave2.add(claimed.get().getJobId());
                    }
                    return null;
                }));
            }
            wave2Gate.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            wave2Pool.shutdownNow();
        }

        Set<String> uniqueWave2 = new HashSet<>(claimedInWave2);
        assertEquals(claimedInWave2.size(), uniqueWave2.size(), "No job may be claimed twice after rejection release");
        assertTrue(uniqueWave2.containsAll(jobIds), "Every released job must be re-eligible and claimed");
    }
}
