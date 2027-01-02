package com.upgradeguard.project.repository;

import com.upgradeguard.project.entity.Project;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectRepository extends JpaRepository<Project, UUID> {
    Page<Project> findByOwnerUserIdAndDeletedAtIsNull(UUID ownerUserId, Pageable pageable);
    List<Project> findByOwnerUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(UUID ownerUserId);
    Optional<Project> findByIdAndOwnerUserIdAndDeletedAtIsNull(UUID id, UUID ownerUserId);
    boolean existsByIdAndOwnerUserIdAndDeletedAtIsNull(UUID id, UUID ownerUserId);
}
