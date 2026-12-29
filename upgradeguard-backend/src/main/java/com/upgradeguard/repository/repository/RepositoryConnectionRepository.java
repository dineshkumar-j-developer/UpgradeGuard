package com.upgradeguard.repository.repository;

import com.upgradeguard.repository.entity.RepositoryConnection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RepositoryConnectionRepository extends JpaRepository<RepositoryConnection, UUID> {
    List<RepositoryConnection> findByProjectId(UUID projectId);

    boolean existsByProjectIdAndProviderAndProviderRepositoryId(
            UUID projectId,
            String provider,
            String providerRepositoryId
    );

    @Query("""
            SELECT r FROM RepositoryConnection r
            JOIN Project p ON p.id = r.projectId
            WHERE r.id = :repositoryId
              AND p.ownerUserId = :ownerUserId
              AND p.deletedAt IS NULL
            """)
    Optional<RepositoryConnection> findOwnedById(
            @Param("repositoryId") UUID repositoryId,
            @Param("ownerUserId") UUID ownerUserId
    );
}
