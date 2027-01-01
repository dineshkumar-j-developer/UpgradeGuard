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
}
