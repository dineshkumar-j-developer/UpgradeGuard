package com.upgradeguard.analysis.repository;

import com.upgradeguard.analysis.entity.AnalysisRunEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;
import java.util.UUID;

public interface AnalysisRunRepository
        extends JpaRepository<AnalysisRunEntity, UUID>,
        JpaSpecificationExecutor<AnalysisRunEntity> {

    Optional<AnalysisRunEntity> findByAnalysisId(String analysisId);

    Optional<AnalysisRunEntity> findByAnalysisIdAndOwnerUserId(String analysisId, UUID ownerUserId);

    boolean existsByAnalysisId(String analysisId);

    void deleteByAnalysisId(String analysisId);
}
