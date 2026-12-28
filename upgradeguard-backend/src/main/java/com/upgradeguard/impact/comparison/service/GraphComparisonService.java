package com.upgradeguard.impact.comparison.service;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.dto.GraphComparisonSummaryResponse;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.upgrade.dto.ContextBeforeAfterResponse;
import com.upgradeguard.upgrade.dto.UpgradeSimulationRequest;
import com.upgradeguard.upgrade.dto.UpgradeSimulationResponse;
import com.upgradeguard.upgrade.service.UpgradeSimulationService;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Reuses {@link UpgradeSimulationService} and {@link DependencyGraphComparator}
 * to produce deterministic before/after graph comparisons.
 */
@Service
public class GraphComparisonService {

    private final UpgradeSimulationService upgradeSimulationService;
    private final DependencyGraphComparator graphComparator;

    public GraphComparisonService(
            UpgradeSimulationService upgradeSimulationService,
            DependencyGraphComparator graphComparator
    ) {
        this.upgradeSimulationService = upgradeSimulationService;
        this.graphComparator = graphComparator;
    }

    public GraphComparisonResponse simulateAndCompare(UpgradeSimulationRequest request)
            throws IOException, InterruptedException {
        UpgradeSimulationResponse simulation = upgradeSimulationService.simulate(request);
        return compareSimulation(simulation);
    }

    public GraphComparisonResponse compareSimulation(UpgradeSimulationResponse simulation) {
        if (simulation == null) {
            throw new IllegalArgumentException("Simulation response is required.");
        }

        List<ContextComparisonResponse> contextComparisons = new ArrayList<>();
        List<DiagnosticResponse> diagnostics = new ArrayList<>(simulation.diagnostics());

        for (ContextBeforeAfterResponse pair : simulation.contexts()) {
            ContextComparisonResponse comparison =
                    graphComparator.compare(pair.before(), pair.after());
            contextComparisons.add(comparison);
            for (ModuleComparisonResponse module : comparison.moduleComparisons()) {
                diagnostics.addAll(module.diagnostics());
            }
        }

        contextComparisons.sort(Comparator.comparing(c -> Objects.toString(c.contextId(), "")));

        int changedContexts = 0;
        int totalModules = 0;
        int changedModules = 0;
        int added = 0;
        int removed = 0;
        int versionChanges = 0;
        int scopeChanges = 0;
        int relationshipChanges = 0;
        int exclusionChanges = 0;
        int newlyUnresolved = 0;
        int newlyResolved = 0;
        int incompleteMissing = 0;

        for (ContextComparisonResponse ctx : contextComparisons) {
            if (ctx.hasChanges()) {
                changedContexts++;
            }
            for (ModuleComparisonResponse mod : ctx.moduleComparisons()) {
                totalModules++;
                if (mod.hasChanges()) {
                    changedModules++;
                }
                for (DependencyChangeResponse change : mod.changes()) {
                    switch (change.changeType()) {
                        case ADDED -> added++;
                        case REMOVED -> removed++;
                        case VERSION_CHANGED -> versionChanges++;
                        case SCOPE_CHANGED -> scopeChanges++;
                        case RELATIONSHIP_CHANGED -> relationshipChanges++;
                        case EXCLUSION_CHANGED -> exclusionChanges++;
                        case NEWLY_UNRESOLVED -> newlyUnresolved++;
                        case NEWLY_RESOLVED -> newlyResolved++;
                        case MISSING_IN_INCOMPLETE_GRAPH -> incompleteMissing++;
                    }
                }
            }
        }

        GraphComparisonSummaryResponse summary = new GraphComparisonSummaryResponse(
                contextComparisons.size(),
                changedContexts,
                totalModules,
                changedModules,
                added,
                removed,
                versionChanges,
                scopeChanges,
                relationshipChanges,
                exclusionChanges,
                newlyUnresolved,
                newlyResolved,
                incompleteMissing
        );

        return new GraphComparisonResponse(
                simulation.project(),
                simulation.simulationStatus(),
                summary,
                simulation.upgrades(),
                List.copyOf(contextComparisons),
                List.copyOf(diagnostics),
                GraphComparisonResponse.DEFAULT_COMPATIBILITY_NOTE
        );
    }
}
