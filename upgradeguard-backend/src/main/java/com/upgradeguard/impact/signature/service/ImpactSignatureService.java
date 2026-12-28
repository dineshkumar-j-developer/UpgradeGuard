package com.upgradeguard.impact.signature.service;

import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.service.GraphComparisonService;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import com.upgradeguard.impact.signature.dto.ImpactSignatureResponse;
import com.upgradeguard.impact.signature.dto.ImpactSignatureSummaryResponse;
import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Generates configuration-specific impact signatures by reusing
 * {@link GraphComparisonService} and {@link ImpactSignatureGenerator}.
 */
@Service
public class ImpactSignatureService {

    private final GraphComparisonService graphComparisonService;
    private final ImpactSignatureGenerator signatureGenerator;

    public ImpactSignatureService(
            GraphComparisonService graphComparisonService,
            ImpactSignatureGenerator signatureGenerator
    ) {
        this.graphComparisonService = graphComparisonService;
        this.signatureGenerator = signatureGenerator;
    }

    public ImpactSignatureResponse simulateAndGenerate(UpgradeSimulationRequest request)
            throws IOException, InterruptedException {
        GraphComparisonResponse comparison = graphComparisonService.simulateAndCompare(request);
        return generateFromComparison(comparison);
    }

    public ImpactSignatureResponse generateFromComparison(GraphComparisonResponse comparison) {
        if (comparison == null) {
            throw new IllegalArgumentException("Graph comparison response is required.");
        }

        List<ImpactSignature> signatures = new ArrayList<>();
        for (ContextComparisonResponse contextComparison : comparison.contexts()) {
            signatures.add(signatureGenerator.generateForContext(contextComparison));
        }

        signatures.sort(Comparator.comparing(s -> Objects.toString(s.contextId(), "")));

        Set<String> distinctFullHashes = new LinkedHashSet<>();
        int fullCount = 0;
        int partialCount = 0;
        int unavailableCount = 0;
        int changedCount = 0;
        int unchangedCount = 0;
        int totalModuleSignatures = 0;

        for (ImpactSignature sig : signatures) {
            totalModuleSignatures += sig.moduleSignatures().size();
            if (sig.hasChanges()) {
                changedCount++;
            } else {
                unchangedCount++;
            }
            switch (sig.confidence()) {
                case "FULL" -> {
                    fullCount++;
                    distinctFullHashes.add(sig.signatureHash());
                }
                case "PARTIAL" -> partialCount++;
                default -> unavailableCount++;
            }
        }

        ImpactSignatureSummaryResponse summary = new ImpactSignatureSummaryResponse(
                signatures.size(),
                distinctFullHashes.size(),
                fullCount,
                partialCount,
                unavailableCount,
                changedCount,
                unchangedCount,
                totalModuleSignatures
        );

        return new ImpactSignatureResponse(
                comparison.project(),
                comparison.simulationStatus(),
                summary,
                List.copyOf(signatures),
                comparison.diagnostics(),
                ImpactSignatureResponse.DEFAULT_COMPATIBILITY_NOTE
        );
    }
}
