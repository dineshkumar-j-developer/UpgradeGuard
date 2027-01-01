package com.upgradeguard.impact.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ImpactFindingRepository extends JpaRepository<ImpactFindingEntity, UUID> {

    List<ImpactFindingEntity>
    findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscContextKeyAscDimensionAscFindingCodeAscSignatureHashAsc(
            UUID snapshotId,
            UUID ownerUserId
    );

    @Query("""
            SELECT f.snapshotId AS snapshotId,
                   f.dimension AS dimension,
                   f.riskCategory AS riskCategory,
                   f.confidenceLevel AS confidenceLevel,
                   f.findingCode AS findingCode,
                   COUNT(f) AS findingCount
            FROM ImpactFindingEntity f
            WHERE f.ownerUserId = :ownerUserId
              AND f.snapshotId IN :snapshotIds
            GROUP BY f.snapshotId, f.dimension, f.riskCategory, f.confidenceLevel, f.findingCode
            """)
    List<ImpactFindingAggregateRow> summarizeBySnapshotIdsAndOwnerUserId(
            @Param("snapshotIds") Collection<UUID> snapshotIds,
            @Param("ownerUserId") UUID ownerUserId
    );

    void deleteBySnapshotIdAndOwnerUserId(UUID snapshotId, UUID ownerUserId);

    interface ImpactFindingAggregateRow {
        UUID getSnapshotId();
        String getDimension();
        String getRiskCategory();
        String getConfidenceLevel();
        String getFindingCode();
        long getFindingCount();
    }
}
