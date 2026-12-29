package com.upgradeguard.github.repository;

import com.upgradeguard.github.entity.UserGitHubGrant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserGitHubGrantRepository extends JpaRepository<UserGitHubGrant, UUID> {
    Optional<UserGitHubGrant> findByUserIdAndInstallationId(UUID userId, UUID installationId);
    Optional<UserGitHubGrant> findByIdAndUserId(UUID id, UUID userId);
    List<UserGitHubGrant> findByUserId(UUID userId);
}
