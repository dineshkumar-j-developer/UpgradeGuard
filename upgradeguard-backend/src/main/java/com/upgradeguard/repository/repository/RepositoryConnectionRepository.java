package com.upgradeguard.repository.repository;

import com.upgradeguard.repository.entity.RepositoryConnection;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RepositoryConnectionRepository
        extends JpaRepository<RepositoryConnection, UUID> {

    List<RepositoryConnection> findByProjectId(UUID projectId);
}