package com.upgradeguard.github.repository;

import com.upgradeguard.github.entity.GitHubOAuthState;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GitHubOAuthStateRepository extends JpaRepository<GitHubOAuthState, String> {
}
