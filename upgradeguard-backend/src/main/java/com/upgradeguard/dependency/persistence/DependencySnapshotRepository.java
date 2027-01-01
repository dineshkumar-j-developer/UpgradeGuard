package com.upgradeguard.dependency.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DependencySnapshotRepository extends JpaRepository<DependencySnapshotEntity, UUID> {
    List<DependencySnapshotEntity> findByRepositoryIdAndOwnerUserIdOrderByCreatedAtDesc(UUID repositoryId, UUID ownerUserId);
    Optional<DependencySnapshotEntity> findByIdAndRepositoryIdAndOwnerUserId(UUID id, UUID repositoryId, UUID ownerUserId);
    Optional<DependencySnapshotEntity> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);
}
