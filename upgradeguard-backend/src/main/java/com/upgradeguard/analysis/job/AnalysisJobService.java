package com.upgradeguard.analysis.job;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upgradeguard.analysis.dto.AnalysisResponse;
import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.service.AnalysisOrchestrationService;
import com.upgradeguard.analysis.service.AnalysisPersistenceService;
import com.upgradeguard.common.exception.ResourceNotFoundException;
import com.upgradeguard.dependency.persistence.DependencySnapshotRepository;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.service.DockerMavenValidationRunner;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages durable background analysis jobs: submission, owner-scoped retrieval,
 * cancellation, retry, pessimistic-lock claiming, execution with progress/heartbeats,
 * and stale-job recovery.
 */
@Service
public class AnalysisJobService {

    private static final int DEFAULT_MAX_RETRIES = 3;
    private static final int MAX_PAGE_SIZE = 100;
    private static final List<AnalysisJobStatus> ACTIVE_STATUSES = List.of(
            AnalysisJobStatus.QUEUED, AnalysisJobStatus.RUNNING, AnalysisJobStatus.CANCEL_REQUESTED
    );
    private static final String FAILURE_INVALID_REQUEST = "INVALID_REQUEST";
    private static final String FAILURE_WORKER_INTERRUPTED = "WORKER_INTERRUPTED";
    private static final String FAILURE_EXECUTION_ERROR = "EXECUTION_ERROR";

    private final AnalysisJobRepository jobRepository;
    private final AnalysisOrchestrationService orchestrationService;
    private final AnalysisPersistenceService persistenceService;
    private final DependencySnapshotRepository snapshotRepository;
    private final ObjectMapper objectMapper;
    private final DockerMavenValidationRunner validationRunner;
    private final int maxActiveJobsPerUser;
    private final int maxGlobalActiveJobs;
    private final Map<String, String> activeContainerByJobId = new ConcurrentHashMap<>();

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    public AnalysisJobService(
            AnalysisJobRepository jobRepository,
            AnalysisOrchestrationService orchestrationService,
            AnalysisPersistenceService persistenceService,
            DependencySnapshotRepository snapshotRepository,
            ObjectMapper objectMapper
    ) {
        this(jobRepository, orchestrationService, persistenceService, snapshotRepository, objectMapper, null, 5, 100);
    }

    public AnalysisJobService(
            AnalysisJobRepository jobRepository,
            AnalysisOrchestrationService orchestrationService,
            AnalysisPersistenceService persistenceService,
            DependencySnapshotRepository snapshotRepository,
            ObjectMapper objectMapper,
            DockerMavenValidationRunner validationRunner
    ) {
        this(jobRepository, orchestrationService, persistenceService, snapshotRepository, objectMapper, validationRunner, 5, 100);
    }

    @Autowired
    public AnalysisJobService(
            AnalysisJobRepository jobRepository,
            AnalysisOrchestrationService orchestrationService,
            AnalysisPersistenceService persistenceService,
            DependencySnapshotRepository snapshotRepository,
            ObjectMapper objectMapper,
            DockerMavenValidationRunner validationRunner,
            @org.springframework.beans.factory.annotation.Value("${upgradeguard.jobs.max-active-per-user:5}") int maxActiveJobsPerUser,
            @org.springframework.beans.factory.annotation.Value("${upgradeguard.jobs.max-global-active:100}") int maxGlobalActiveJobs
    ) {
        this.jobRepository = jobRepository;
        this.orchestrationService = orchestrationService;
        this.persistenceService = persistenceService;
        this.snapshotRepository = snapshotRepository;
        this.objectMapper = objectMapper;
        this.validationRunner = validationRunner;
        this.maxActiveJobsPerUser = Math.max(1, maxActiveJobsPerUser);
        this.maxGlobalActiveJobs = Math.max(1, maxGlobalActiveJobs);
    }

    @Transactional
    public AnalysisJobResponse submitJob(UUID ownerUserId, ValidationRequest request) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException("Authenticated ownerUserId is required.");
        }
        if (request == null || request.upgrades() == null || request.upgrades().isEmpty()) {
            throw new IllegalArgumentException("At least one upgrade proposal is required.");
        }
        // Serialize quota check + insert across concurrent transactions in PostgreSQL
        // (zero schema changes required; lock is automatically released on commit/rollback).
        acquireQuotaAdvisoryLock();
        long userActive = jobRepository.countByOwnerUserIdAndStatusIn(ownerUserId, ACTIVE_STATUSES);
        if (userActive >= maxActiveJobsPerUser) {
            throw new com.upgradeguard.common.exception.RateLimitExceededException(
                    "Per-user active analysis job quota exceeded (max " + maxActiveJobsPerUser + ").",
                    60
            );
        }
        long globalActive = jobRepository.countByStatusIn(ACTIVE_STATUSES);
        if (globalActive >= maxGlobalActiveJobs) {
            throw new com.upgradeguard.common.exception.RateLimitExceededException(
                    "Global analysis job queue is full. Please retry later.",
                    60
            );
        }
        validateSnapshotOwnership(ownerUserId, request.snapshotId(), request.upgradedSnapshotId());

        String payloadJson = serializeRequest(request);
        String sanitizedRepo = request.repositoryUrl() == null
                ? null
                : DependencyContextGraphApiService.sanitize(request.repositoryUrl().trim());
        String jobId = "job-" + UUID.randomUUID().toString().substring(0, 12);

        AnalysisJobEntity entity = new AnalysisJobEntity(
                jobId,
                ownerUserId,
                sanitizedRepo,
                request.snapshotId(),
                request.upgradedSnapshotId(),
                null,
                payloadJson,
                0,
                DEFAULT_MAX_RETRIES
        );
        return AnalysisJobResponse.from(jobRepository.saveAndFlush(entity));
    }

    @Transactional(readOnly = true)
    public AnalysisJobResponse getJob(UUID ownerUserId, String jobId) {
        return AnalysisJobResponse.from(requireOwnedJob(ownerUserId, jobId));
    }

    @Transactional(readOnly = true)
    public AnalysisResponse getJobResult(UUID ownerUserId, String jobId) {
        AnalysisJobEntity job = requireOwnedJob(ownerUserId, jobId);
        if (job.getStatus() != AnalysisJobStatus.COMPLETED || job.getAnalysisId() == null) {
            throw new IllegalStateException(
                    "Job " + jobId + " does not have a completed analysis result (status=" + job.getStatus() + ")."
            );
        }
        return persistenceService.getByAnalysisIdForOwner(ownerUserId, job.getAnalysisId());
    }

    @Transactional(readOnly = true)
    public AnalysisJobPageResponse listJobs(UUID ownerUserId, int page, int size) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException("Authenticated ownerUserId is required.");
        }
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        Page<AnalysisJobEntity> result = jobRepository.findByOwnerUserIdOrderByCreatedAtDesc(
                ownerUserId, PageRequest.of(safePage, safeSize)
        );
        List<AnalysisJobResponse> items = result.getContent().stream()
                .map(AnalysisJobResponse::from)
                .toList();
        return new AnalysisJobPageResponse(items, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }

    @Transactional
    public AnalysisJobResponse requestCancellation(UUID ownerUserId, String jobId) {
        AnalysisJobEntity job = requireOwnedJob(ownerUserId, jobId);
        job.requestCancellation();
        AnalysisJobEntity saved = jobRepository.saveAndFlush(job);
        // Best-effort immediate termination of active validation container belonging to this owner's job.
        String containerName = activeContainerByJobId.get(job.getJobId());
        if (containerName != null && validationRunner != null) {
            validationRunner.cancelContainer(containerName);
        }
        return AnalysisJobResponse.from(saved);
    }

    @Transactional
    public AnalysisJobResponse retryJob(UUID ownerUserId, String jobId) {
        AnalysisJobEntity original = requireOwnedJob(ownerUserId, jobId);
        if (original.getStatus() != AnalysisJobStatus.FAILED) {
            throw new IllegalStateException("Only FAILED jobs can be retried (current status=" + original.getStatus() + ").");
        }
        if (FAILURE_INVALID_REQUEST.equals(original.getFailureCategory())) {
            throw new IllegalStateException("Job " + jobId + " failed with a permanent INVALID_REQUEST error and cannot be retried.");
        }
        if (original.getRetryCount() >= original.getMaxRetries()) {
            throw new IllegalStateException("Job " + jobId + " has reached its maximum retry limit (" + original.getMaxRetries() + ").");
        }

        // Revalidate snapshot ownership before enqueueing retry.
        validateSnapshotOwnership(ownerUserId, original.getSnapshotId(), original.getUpgradedSnapshotId());

        String newJobId = "job-" + UUID.randomUUID().toString().substring(0, 12);
        String rootParentId = original.getParentJobId() != null ? original.getParentJobId() : original.getJobId();
        AnalysisJobEntity retry = new AnalysisJobEntity(
                newJobId,
                ownerUserId,
                original.getRepositoryUrl(),
                original.getSnapshotId(),
                original.getUpgradedSnapshotId(),
                rootParentId,
                original.getRequestPayloadJson(),
                original.getRetryCount() + 1,
                original.getMaxRetries()
        );
        return AnalysisJobResponse.from(jobRepository.saveAndFlush(retry));
    }

    /**
     * Atomically claims the oldest QUEUED job using pessimistic row locking
     * so multiple workers can never claim or execute the same job concurrently.
     */
    @Transactional
    public Optional<AnalysisJobEntity> claimNextJob(String workerId) {
        List<AnalysisJobEntity> queued = jobRepository.findQueuedForClaim(PageRequest.of(0, 1));
        if (queued.isEmpty()) {
            return Optional.empty();
        }
        AnalysisJobEntity job = queued.get(0);
        if (job.getStatus() != AnalysisJobStatus.QUEUED) {
            return Optional.empty();
        }
        job.markRunning(workerId);
        return Optional.of(jobRepository.saveAndFlush(job));
    }

    public void executeClaimedJob(AnalysisJobEntity claimedJob) {
        String jobId = claimedJob.getJobId();
        try {
            ValidationRequest request = deserializeRequest(claimedJob.getRequestPayloadJson());
            AnalysisProgressListener listener = new AnalysisProgressListener() {
                @Override
                public void onStage(String stage, int progressPercent) {
                    updateProgressSafely(jobId, stage, progressPercent);
                }

                @Override
                public boolean isCancellationRequested() {
                    return isCancelRequested(jobId);
                }

                @Override
                public void onContainerStarted(String containerName) {
                    if (containerName != null && !containerName.isBlank()) {
                        activeContainerByJobId.put(jobId, containerName);
                    }
                }

                @Override
                public void onContainerFinished(String containerName) {
                    activeContainerByJobId.remove(jobId, containerName);
                }
            };

            if (listener.isCancellationRequested()) {
                confirmCancelledSafely(jobId);
                return;
            }

            AnalysisResponse response = orchestrationService.runAnalysis(request, claimedJob.getOwnerUserId(), listener);

            if (isCancelRequested(jobId)) {
                confirmCancelledSafely(jobId);
                return;
            }
            markCompletedSafely(jobId, response.analysisId());
        } catch (JobCancelledException e) {
            confirmCancelledSafely(jobId);
        } catch (IllegalArgumentException e) {
            markFailedSafely(jobId, FAILURE_INVALID_REQUEST, sanitize(e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (isCancelRequested(jobId)) {
                confirmCancelledSafely(jobId);
            } else {
                markFailedSafely(jobId, FAILURE_WORKER_INTERRUPTED, "Worker thread was interrupted.");
            }
        } catch (Exception e) {
            markFailedSafely(jobId, FAILURE_EXECUTION_ERROR, sanitize(e.getMessage()));
        } finally {
            activeContainerByJobId.remove(jobId);
        }
    }

    /**
     * Safely releases a single job whose claim could not be submitted to the worker's
     * executor. Uses a pessimistic row lock and verifies that the job is still owned
     * by {@code workerId} so concurrent completion, cancellation, or reassignment
     * is never overwritten.
     *
     * @return {@code true} if the job was returned to {@code QUEUED}, {@code false} otherwise
     */
    @Transactional
    public boolean releaseRejectedJob(String jobId, String workerId) {
        if (jobId == null || jobId.isBlank() || workerId == null || workerId.isBlank()) {
            return false;
        }
        Optional<AnalysisJobEntity> opt = jobRepository.findByJobIdForUpdate(jobId);
        if (opt.isEmpty()) {
            return false;
        }
        AnalysisJobEntity job = opt.get();
        if (!workerId.equals(job.getWorkerId())) {
            return false;
        }
        if (job.getStatus() == AnalysisJobStatus.RUNNING) {
            job.releaseRejectedClaim();
            jobRepository.saveAndFlush(job);
            return true;
        }
        if (job.getStatus() == AnalysisJobStatus.CANCEL_REQUESTED) {
            job.confirmCancelled();
            jobRepository.saveAndFlush(job);
            return false;
        }
        return false;
    }

    /**
     * Detects RUNNING/CANCEL_REQUESTED jobs whose heartbeat exceeded {@code leaseDuration}.
     * Re-queues eligible interrupted jobs so queued/in-flight work survives crashes and restarts.
     */
    @Transactional
    public int recoverStaleJobs(Duration leaseDuration) {
        if (leaseDuration == null || leaseDuration.isZero() || leaseDuration.isNegative()) {
            throw new IllegalArgumentException("leaseDuration must be positive.");
        }
        Instant staleBefore = Instant.now().minus(leaseDuration);
        List<AnalysisJobEntity> stale = jobRepository.findStaleActiveJobs(staleBefore);
        int recovered = 0;
        for (AnalysisJobEntity job : stale) {
            if (job.getStatus() == AnalysisJobStatus.CANCEL_REQUESTED) {
                job.confirmCancelled();
            } else if (job.getRetryCount() < job.getMaxRetries()) {
                job.requeueAfterStaleLease("Worker lease expired; job automatically re-queued for recovery.");
            } else {
                job.markFailed(FAILURE_WORKER_INTERRUPTED,
                        "Worker lease expired and maximum retry limit was reached.");
            }
            jobRepository.save(job);
            recovered++;
        }
        if (recovered > 0) {
            jobRepository.flush();
        }
        return recovered;
    }

    @Transactional
    protected void updateProgressSafely(String jobId, String stage, int percent) {
        jobRepository.findByJobId(jobId).ifPresent(j -> {
            if (j.getStatus() == AnalysisJobStatus.RUNNING || j.getStatus() == AnalysisJobStatus.CANCEL_REQUESTED) {
                j.updateProgress(stage, percent);
                jobRepository.saveAndFlush(j);
            }
        });
    }

    @Transactional(readOnly = true)
    protected boolean isCancelRequested(String jobId) {
        return jobRepository.findByJobId(jobId)
                .map(j -> j.getStatus() == AnalysisJobStatus.CANCEL_REQUESTED
                        || j.getStatus() == AnalysisJobStatus.CANCELLED)
                .orElse(false);
    }

    @Transactional
    protected void markCompletedSafely(String jobId, String analysisId) {
        jobRepository.findByJobId(jobId).ifPresent(j -> {
            if (j.getStatus() == AnalysisJobStatus.RUNNING || j.getStatus() == AnalysisJobStatus.CANCEL_REQUESTED) {
                j.markCompleted(analysisId);
                jobRepository.saveAndFlush(j);
            }
        });
    }

    @Transactional
    protected void markFailedSafely(String jobId, String category, String sanitizedMsg) {
        jobRepository.findByJobId(jobId).ifPresent(j -> {
            if (!j.getStatus().isTerminal()) {
                j.markFailed(category, sanitizedMsg);
                jobRepository.saveAndFlush(j);
            }
        });
    }

    @Transactional
    protected void confirmCancelledSafely(String jobId) {
        jobRepository.findByJobId(jobId).ifPresent(j -> {
            if (j.getStatus() == AnalysisJobStatus.CANCEL_REQUESTED || j.getStatus() == AnalysisJobStatus.RUNNING
                    || j.getStatus() == AnalysisJobStatus.QUEUED) {
                j.confirmCancelled();
                jobRepository.saveAndFlush(j);
            }
        });
    }

    private AnalysisJobEntity requireOwnedJob(UUID ownerUserId, String jobId) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException("Authenticated ownerUserId is required.");
        }
        if (jobId == null || jobId.isBlank()) {
            throw new IllegalArgumentException("jobId must not be blank.");
        }
        return jobRepository.findByJobIdAndOwnerUserId(jobId.trim(), ownerUserId)
                .orElseThrow(() -> new AnalysisNotFoundException("Job not found: " + jobId));
    }

    private void acquireQuotaAdvisoryLock() {
        if (entityManager == null) {
            return;
        }
        // Fixed 64-bit advisory lock key dedicated to UpgradeGuard job-submission quotas.
        entityManager.createNativeQuery("SELECT pg_advisory_xact_lock(7418529630147)").getSingleResult();
    }

    private void validateSnapshotOwnership(UUID ownerUserId, UUID snapshotId, UUID upgradedSnapshotId) {
        if (snapshotId == null && upgradedSnapshotId == null) {
            return;
        }
        if (snapshotId == null) {
            throw new IllegalArgumentException("upgradedSnapshotId cannot be specified without snapshotId.");
        }
        if (snapshotId.equals(upgradedSnapshotId)) {
            throw new IllegalArgumentException("Original snapshotId and upgradedSnapshotId must be distinct.");
        }
        if (snapshotRepository == null) {
            return;
        }
        var original = snapshotRepository.findByIdAndOwnerUserId(snapshotId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Dependency snapshot not found: " + snapshotId));
        if (upgradedSnapshotId != null) {
            var upgraded = snapshotRepository.findByIdAndOwnerUserId(upgradedSnapshotId, ownerUserId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Upgraded dependency snapshot not found: " + upgradedSnapshotId));
            if (!Objects.equals(original.getRepositoryId(), upgraded.getRepositoryId())) {
                throw new IllegalArgumentException("Original and upgraded snapshots must belong to the same repository.");
            }
        }
    }

    private String serializeRequest(ValidationRequest request) {
        try {
            return objectMapper.writeValueAsString(request);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize analysis job request payload.", e);
        }
    }

    private ValidationRequest deserializeRequest(String json) {
        try {
            return objectMapper.readValue(json, ValidationRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Stored job request payload could not be deserialized.", e);
        }
    }

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "Analysis job execution failed.";
        }
        return DependencyContextGraphApiService.sanitize(message);
    }

    public static class JobCancelledException extends RuntimeException {
        public JobCancelledException(String message) {
            super(message);
        }
    }
}
