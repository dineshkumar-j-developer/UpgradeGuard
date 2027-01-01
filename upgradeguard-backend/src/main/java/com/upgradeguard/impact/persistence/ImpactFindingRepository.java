package com.upgradeguard.impact.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ImpactFindingRepository extends JpaRepository<ImpactFindingEntity, UUID> {

    List<ImpactFindingEntity>
    findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscContextKeyAscDimensionAscFindingCodeAscSignatureHashAsc(
            UUID snapshotId,
            UUID ownerUserId
    );

    void deleteBySnapshotIdAndOwnerUserId(UUID snapshotId, UUID ownerUserId);
}
