package com.upgradeguard.github.repository;

import com.upgradeguard.github.entity.GitHubInstallation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface GitHubInstallationRepository extends JpaRepository<GitHubInstallation, UUID> {
    Optional<GitHubInstallation> findByGithubInstallationId(long githubInstallationId);
}
