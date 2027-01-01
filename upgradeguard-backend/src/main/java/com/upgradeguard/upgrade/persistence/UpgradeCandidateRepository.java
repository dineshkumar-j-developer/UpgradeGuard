package com.upgradeguard.upgrade.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface UpgradeCandidateRepository extends JpaRepository<UpgradeCandidateEntity, UUID> {

    List<UpgradeCandidateEntity>
    findBySnapshotIdAndOwnerUserIdOrderByModuleSourceFileAscGroupIdAscArtifactIdAscClassifierAscCandidateVersionAsc(
            UUID snapshotId,
            UUID ownerUserId
    );

    void deleteBySnapshotIdAndOwnerUserId(UUID snapshotId, UUID ownerUserId);
}
