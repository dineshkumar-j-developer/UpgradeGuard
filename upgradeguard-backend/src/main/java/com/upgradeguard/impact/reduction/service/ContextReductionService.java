package com.upgradeguard.impact.reduction.service;

import com.upgradeguard.impact.reduction.dto.ContextReductionResponse;
import com.upgradeguard.impact.signature.dto.ImpactSignatureResponse;
import com.upgradeguard.impact.signature.service.ImpactSignatureService;
import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import org.springframework.stereotype.Service;

import java.io.IOException;

/**
 * Orchestrates coverage-preserving build-context reduction by reusing
 * {@link ImpactSignatureService} and {@link BuildContextReducer}.
 */
@Service
public class ContextReductionService {

    private final ImpactSignatureService impactSignatureService;
    private final BuildContextReducer buildContextReducer;

    public ContextReductionService(
            ImpactSignatureService impactSignatureService,
            BuildContextReducer buildContextReducer
    ) {
        this.impactSignatureService = impactSignatureService;
        this.buildContextReducer = buildContextReducer;
    }

    public ContextReductionResponse simulateAndReduce(UpgradeSimulationRequest request)
            throws IOException, InterruptedException {
        ImpactSignatureResponse signatureResponse =
                impactSignatureService.simulateAndGenerate(request);
        return reduceFromSignatures(signatureResponse);
    }

    public ContextReductionResponse reduceFromSignatures(ImpactSignatureResponse signatureResponse) {
        if (signatureResponse == null) {
            throw new IllegalArgumentException("Impact signature response is required.");
        }

        BuildContextReducer.ReductionResult result =
                buildContextReducer.reduce(signatureResponse.signatures());

        return new ContextReductionResponse(
                signatureResponse.project(),
                signatureResponse.simulationStatus(),
                result.summary(),
                result.groups(),
                signatureResponse.diagnostics(),
                ContextReductionResponse.DEFAULT_COMPATIBILITY_NOTE
        );
    }
}
