package com.upgradeguard.analysis.job;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Durable DB-backed background worker with bounded concurrency, bounded internal queue,
 * periodic stale-job recovery, and graceful shutdown.
 *
 * <p>Disabled by default unless {@code upgradeguard.worker.enabled=true} (or worker profile is active).
 */
@Component
public class AnalysisJobWorker {

    private static final Logger log = LoggerFactory.getLogger(AnalysisJobWorker.class);

    private final AnalysisJobService jobService;
    private final boolean enabled;
    private final int concurrency;
    private final int queueCapacity;
    private final long pollIntervalMs;
    private final long leaseSeconds;
    private final String workerId;

    private ThreadPoolExecutor executionPool;
    private ScheduledExecutorService poller;

    public AnalysisJobWorker(
            AnalysisJobService jobService,
            @Value("${upgradeguard.worker.enabled:false}") boolean enabled,
            @Value("${upgradeguard.worker.concurrency:2}") int concurrency,
            @Value("${upgradeguard.worker.queue-capacity:20}") int queueCapacity,
            @Value("${upgradeguard.worker.poll-interval-ms:2000}") long pollIntervalMs,
            @Value("${upgradeguard.worker.lease-seconds:120}") long leaseSeconds
    ) {
        this.jobService = jobService;
        this.enabled = enabled;
        this.concurrency = Math.max(1, concurrency);
        this.queueCapacity = Math.max(1, queueCapacity);
        this.pollIntervalMs = Math.max(250, pollIntervalMs);
        this.leaseSeconds = Math.max(10, leaseSeconds);
        this.workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @PostConstruct
    public void start() {
        if (!enabled) {
            return;
        }
        this.executionPool = new ThreadPoolExecutor(
                concurrency,
                concurrency,
                60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                r -> {
                    Thread t = new Thread(r, "ug-analysis-" + workerId);
                    t.setDaemon(false);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
        this.poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ug-poller-" + workerId);
            t.setDaemon(true);
            return t;
        });
        this.poller.scheduleWithFixedDelay(this::pollOnce, pollIntervalMs, pollIntervalMs, TimeUnit.MILLISECONDS);
        log.info("AnalysisJobWorker started (workerId={}, concurrency={}, queueCapacity={}, pollIntervalMs={}, leaseSeconds={})",
                workerId, concurrency, queueCapacity, pollIntervalMs, leaseSeconds);
    }

    public void pollOnce() {
        try {
            int recovered = jobService.recoverStaleJobs(Duration.ofSeconds(leaseSeconds));
            if (recovered > 0) {
                log.info("Recovered {} stale analysis job(s).", recovered);
            }
            if (executionPool == null || executionPool.getQueue().remainingCapacity() == 0) {
                return;
            }
            Optional<AnalysisJobEntity> claimed = jobService.claimNextJob(workerId);
            if (claimed.isEmpty()) {
                return;
            }
            AnalysisJobEntity job = claimed.get();
            try {
                executionPool.execute(() -> jobService.executeClaimedJob(job));
            } catch (RejectedExecutionException ex) {
                boolean released = jobService.releaseRejectedJob(job.getJobId(), workerId);
                if (released) {
                    log.warn("Execution pool rejected job {} (workerId={}); released back to QUEUED without consuming a retry.",
                            job.getJobId(), workerId);
                } else {
                    log.warn("Execution pool rejected job {} (workerId={}); claim was already changed or cancelled and was not overwritten.",
                            job.getJobId(), workerId);
                }
            }
        } catch (Exception e) {
            log.warn("AnalysisJobWorker poll error: {}", e.getMessage());
        }
    }

    String getWorkerId() {
        return workerId;
    }

    void setExecutionPool(ThreadPoolExecutor executionPool) {
        this.executionPool = executionPool;
    }

    @PreDestroy
    public void shutdown() {
        if (poller != null) {
            poller.shutdownNow();
        }
        if (executionPool != null) {
            executionPool.shutdown();
            try {
                if (!executionPool.awaitTermination(30, TimeUnit.SECONDS)) {
                    executionPool.shutdownNow();
                }
            } catch (InterruptedException e) {
                executionPool.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
