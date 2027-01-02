package com.upgradeguard.impact.risk.service;

import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.service.GraphComparisonService;
import com.upgradeguard.impact.risk.dto.UpgradeRiskAssessment;
import com.upgradeguard.impact.signature.dto.ImpactSignatureResponse;
import com.upgradeguard.impact.signature.service.ImpactSignatureService;
import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.dto.ValidationResponse;
import com.upgradeguard.validation.service.ValidationOrchestrationService;
import org.springframework.stereotype.Service;

import java.io.IOException;

/**
 * Orchestrates end-to-end evidence-based upgrade risk assessment by reusing
 * {@link GraphComparisonService}, {@link ImpactSignatureService},
 * {@link ValidationOrchestrationService}, and {@link UpgradeRiskAssessor}.
 */
@Service
public class UpgradeRiskAssessmentOrchestrationService {

    private final GraphComparisonService graphComparisonService;
    private final ImpactSignatureService impactSignatureService;
    private final ValidationOrchestrationService validationOrchestrationService;
    private final UpgradeRiskAssessor riskAssessor;
    private final com.upgradeguard.validation.service.ManagedRepositoryPathResolver managedRepositoryPathResolver;

    public UpgradeRiskAssessmentOrchestrationService(
            GraphComparisonService graphComparisonService,
            ImpactSignatureService impactSignatureService,
            ValidationOrchestrationService validationOrchestrationService,
            UpgradeRiskAssessor riskAssessor
    ) {
        this(
                graphComparisonService,
                impactSignatureService,
                validationOrchestrationService,
                riskAssessor,
                new com.upgradeguard.validation.service.ManagedRepositoryPathResolver(
                        System.getProperty("java.io.tmpdir") + "/upgradeguard-managed-repos")
        );
    }

    @org.springframework.beans.factory.annotation.Autowired
    public UpgradeRiskAssessmentOrchestrationService(
            GraphComparisonService graphComparisonService,
            ImpactSignatureService impactSignatureService,
            ValidationOrchestrationService validationOrchestrationService,
            UpgradeRiskAssessor riskAssessor,
            com.upgradeguard.validation.service.ManagedRepositoryPathResolver managedRepositoryPathResolver
    ) {
        this.graphComparisonService = graphComparisonService;
        this.impactSignatureService = impactSignatureService;
        this.validationOrchestrationService = validationOrchestrationService;
        this.riskAssessor = riskAssessor;
        this.managedRepositoryPathResolver = managedRepositoryPathResolver;
    }

    public UpgradeRiskAssessment assess(ValidationRequest request)
            throws IOException, InterruptedException {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }

        java.nio.file.Path resolvedRepo = managedRepositoryPathResolver.resolveManagedRepository(
                request.managedRepositoryId()
        );
        UpgradeSimulationRequest simRequest = new UpgradeSimulationRequest(
                request.repositoryUrl(),
                request.buildFiles(),
                request.upgrades(),
                request.jdkVersions(),
                request.operatingSystems(),
                request.userProperties(),
                request.explicitlyActiveProfiles(),
                request.explicitlyInactiveProfiles(),
                request.projectDirectory(),
                request.offline() == null || request.offline(),
                resolvedRepo == null ? null : resolvedRepo.toString(),
                request.maxContexts()
        );

        GraphComparisonResponse comparison = graphComparisonService.simulateAndCompare(simRequest);
        ImpactSignatureResponse signatures = impactSignatureService.generateFromComparison(comparison);
        ValidationResponse validation = validationOrchestrationService.validate(request);
        return riskAssessor.assess(comparison, signatures, validation);
    }
}
