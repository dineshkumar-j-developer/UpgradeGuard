package com.upgradeguard.analysis.job;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AnalysisJobRepository extends JpaRepository<AnalysisJobEntity, UUID> {

    Optional<AnalysisJobEntity> findByJobId(String jobId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM AnalysisJobEntity j WHERE j.jobId = :jobId")
    Optional<AnalysisJobEntity> findByJobIdForUpdate(@Param("jobId") String jobId);

    Optional<AnalysisJobEntity> findByJobIdAndOwnerUserId(String jobId, UUID ownerUserId);

    Page<AnalysisJobEntity> findByOwnerUserIdOrderByCreatedAtDesc(UUID ownerUserId, Pageable pageable);

    long countByOwnerUserIdAndStatusIn(UUID ownerUserId, List<AnalysisJobStatus> statuses);

    long countByStatusIn(List<AnalysisJobStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM AnalysisJobEntity j WHERE j.status = 'QUEUED' ORDER BY j.createdAt ASC")
    List<AnalysisJobEntity> findQueuedForClaim(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT j FROM AnalysisJobEntity j
            WHERE j.status IN ('RUNNING', 'CANCEL_REQUESTED')
              AND (j.lastHeartbeatAt IS NULL OR j.lastHeartbeatAt < :staleBefore)
            """)
    List<AnalysisJobEntity> findStaleActiveJobs(@Param("staleBefore") Instant staleBefore);
}
