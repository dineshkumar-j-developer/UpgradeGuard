package com.upgradeguard.impact.comparison.service;

import com.upgradeguard.dependency.dto.ContextGraphResponse;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.dto.GraphEdgeResponse;
import com.upgradeguard.dependency.dto.GraphNodeResponse;
import com.upgradeguard.dependency.dto.ModuleGraphResponse;
import com.upgradeguard.dependency.dto.OperatingSystemInput;
import com.upgradeguard.dependency.dto.UnresolvedArtifactResponse;
import com.upgradeguard.dependency.graph.ContextDependencyGraph;
import com.upgradeguard.dependency.graph.DependencyGraphEdge;
import com.upgradeguard.dependency.graph.DependencyGraphNode;
import com.upgradeguard.dependency.graph.ModuleDependencyGraph;
import com.upgradeguard.dependency.graph.UnresolvedArtifact;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Deterministically compares before and after Maven dependency graphs per build context
 * and per module while honestly handling COMPLETE, PARTIAL, and FAILED graph states.
 */
@Component
public class DependencyGraphComparator {

    public ContextComparisonResponse compare(
            ContextDependencyGraph before,
            ContextDependencyGraph after
    ) {
        if (before == null && after == null) {
            throw new IllegalArgumentException("At least one context graph is required for comparison.");
        }
        ContextGraphResponse beforeDto = before == null ? null : toDto(before);
        ContextGraphResponse afterDto = after == null ? null : toDto(after);
        return compare(beforeDto, afterDto);
    }

    public ContextComparisonResponse compare(
            ContextGraphResponse before,
            ContextGraphResponse after
    ) {
        if (before == null && after == null) {
            throw new IllegalArgumentException("At least one context graph is required for comparison.");
        }

        ContextGraphResponse ref = before != null ? before : after;
        String beforeStatus = before == null ? "FAILED" : before.resolutionStatus();
        String afterStatus = after == null ? "FAILED" : after.resolutionStatus();
        String contextConfidence = computeConfidence(beforeStatus, afterStatus);

        Map<String, ModuleGraphResponse> beforeModules = indexModules(before);
        Map<String, ModuleGraphResponse> afterModules = indexModules(after);
        Set<String> allModuleKeys = new TreeSet<>();
        allModuleKeys.addAll(beforeModules.keySet());
        allModuleKeys.addAll(afterModules.keySet());

        List<ModuleComparisonResponse> moduleComparisons = new ArrayList<>();
        for (String sourceFile : allModuleKeys) {
            moduleComparisons.add(compareModule(
                    sourceFile,
                    beforeModules.get(sourceFile),
                    afterModules.get(sourceFile)
            ));
        }

        boolean hasChanges = moduleComparisons.stream().anyMatch(ModuleComparisonResponse::hasChanges);

        return new ContextComparisonResponse(
                ref.contextId(),
                ref.jdkVersion(),
                ref.operatingSystem(),
                ref.userProperties(),
                ref.activeProfiles(),
                ref.inactiveProfiles(),
                beforeStatus,
                afterStatus,
                contextConfidence,
                hasChanges,
                List.copyOf(moduleComparisons)
        );
    }

    public ModuleComparisonResponse compareModule(
            String sourceFile,
            ModuleGraphResponse before,
            ModuleGraphResponse after
    ) {
        String beforeStatus = before == null ? "FAILED" : before.resolutionStatus();
        String afterStatus = after == null ? "FAILED" : after.resolutionStatus();
        String moduleCoords = after != null ? after.module() : (before != null ? before.module() : "unknown");
        String confidence = computeConfidence(beforeStatus, afterStatus);

        List<DiagnosticResponse> diagnostics = new ArrayList<>();
        List<DependencyChangeResponse> changes = new ArrayList<>();

        // Always compare unresolved artifact sets honestly across COMPLETE/PARTIAL/FAILED.
        compareUnresolved(before, after, changes);

        if ("FAILED".equals(beforeStatus) || "FAILED".equals(afterStatus)) {
            diagnostics.add(new DiagnosticResponse(
                    sourceFile,
                    "WARNING",
                    "Module graph comparison confidence is UNAVAILABLE (before="
                            + beforeStatus + ", after=" + afterStatus
                            + "). Node additions and removals are not reported as confirmed diffs."
            ));
            sortChanges(changes);
            return new ModuleComparisonResponse(
                    sourceFile,
                    moduleCoords,
                    beforeStatus,
                    afterStatus,
                    confidence,
                    !changes.isEmpty(),
                    List.copyOf(changes),
                    List.copyOf(diagnostics)
            );
        }

        boolean bothComplete = "COMPLETE".equals(beforeStatus) && "COMPLETE".equals(afterStatus);
        if (!bothComplete) {
            diagnostics.add(new DiagnosticResponse(
                    sourceFile,
                    "WARNING",
                    "Module graph comparison is PARTIAL (before="
                            + beforeStatus + ", after=" + afterStatus
                            + "). Missing nodes in an incomplete graph are classified as MISSING_IN_INCOMPLETE_GRAPH rather than REMOVED."
            ));
        }

        compareNodes(before, after, bothComplete, changes);
        compareEdges(before, after, bothComplete, changes);

        sortChanges(changes);
        return new ModuleComparisonResponse(
                sourceFile,
                moduleCoords,
                beforeStatus,
                afterStatus,
                confidence,
                !changes.isEmpty(),
                List.copyOf(changes),
                List.copyOf(diagnostics)
        );
    }

    private void compareNodes(
            ModuleGraphResponse before,
            ModuleGraphResponse after,
            boolean bothComplete,
            List<DependencyChangeResponse> changes
    ) {
        Map<String, GraphNodeResponse> beforeByKey = indexNodes(before);
        Map<String, GraphNodeResponse> afterByKey = indexNodes(after);
        Set<String> allKeys = new TreeSet<>();
        allKeys.addAll(beforeByKey.keySet());
        allKeys.addAll(afterByKey.keySet());

        for (String key : allKeys) {
            GraphNodeResponse b = beforeByKey.get(key);
            GraphNodeResponse a = afterByKey.get(key);

            if (b == null && a != null) {
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.ADDED,
                        key,
                        null,
                        a.version(),
                        null,
                        a.scope(),
                        null,
                        a.depth(),
                        null,
                        a.optional(),
                        List.of(),
                        List.of(),
                        null,
                        null,
                        "Added dependency " + key + ":" + a.version()
                ));
                continue;
            }

            if (b != null && a == null) {
                DependencyChangeType type = bothComplete
                        ? DependencyChangeType.REMOVED
                        : DependencyChangeType.MISSING_IN_INCOMPLETE_GRAPH;
                String detail = bothComplete
                        ? "Removed dependency " + key + ":" + b.version()
                        : "Dependency " + key + ":" + b.version()
                                + " is absent in the incomplete after-graph; not classified as confirmed removal.";
                changes.add(new DependencyChangeResponse(
                        type,
                        key,
                        b.version(),
                        null,
                        b.scope(),
                        null,
                        b.depth(),
                        null,
                        b.optional(),
                        null,
                        List.of(),
                        List.of(),
                        null,
                        null,
                        detail
                ));
                continue;
            }

            if (!Objects.equals(b.version(), a.version())) {
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.VERSION_CHANGED,
                        key,
                        b.version(),
                        a.version(),
                        b.scope(),
                        a.scope(),
                        b.depth(),
                        a.depth(),
                        b.optional(),
                        a.optional(),
                        List.of(),
                        List.of(),
                        null,
                        null,
                        "Version changed from " + b.version() + " to " + a.version()
                ));
            }

            if (!Objects.equals(b.scope(), a.scope())) {
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.SCOPE_CHANGED,
                        key,
                        b.version(),
                        a.version(),
                        b.scope(),
                        a.scope(),
                        b.depth(),
                        a.depth(),
                        b.optional(),
                        a.optional(),
                        List.of(),
                        List.of(),
                        null,
                        null,
                        "Scope changed from " + b.scope() + " to " + a.scope()
                ));
            }

            boolean directnessChanged = (b.depth() == 1) != (a.depth() == 1);
            boolean optionalChanged = b.optional() != a.optional();
            if (directnessChanged || optionalChanged) {
                String detail = directnessChanged
                        ? "Relationship changed from "
                                + (b.depth() == 1 ? "direct" : "transitive")
                                + " to "
                                + (a.depth() == 1 ? "direct" : "transitive")
                        : "Optionality changed from " + b.optional() + " to " + a.optional();
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.RELATIONSHIP_CHANGED,
                        key,
                        b.version(),
                        a.version(),
                        b.scope(),
                        a.scope(),
                        b.depth(),
                        a.depth(),
                        b.optional(),
                        a.optional(),
                        List.of(),
                        List.of(),
                        null,
                        null,
                        detail
                ));
            }
        }
    }

    private void compareEdges(
            ModuleGraphResponse before,
            ModuleGraphResponse after,
            boolean bothComplete,
            List<DependencyChangeResponse> changes
    ) {
        Map<String, GraphEdgeResponse> beforeEdges = indexEdges(before);
        Map<String, GraphEdgeResponse> afterEdges = indexEdges(after);
        Set<String> allEdgeKeys = new TreeSet<>();
        allEdgeKeys.addAll(beforeEdges.keySet());
        allEdgeKeys.addAll(afterEdges.keySet());

        for (String edgeKey : allEdgeKeys) {
            GraphEdgeResponse b = beforeEdges.get(edgeKey);
            GraphEdgeResponse a = afterEdges.get(edgeKey);

            if (b == null && a != null) {
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.RELATIONSHIP_CHANGED,
                        toVersionless(a.to()),
                        null,
                        null,
                        null,
                        a.scope(),
                        null,
                        null,
                        null,
                        a.optional(),
                        List.of(),
                        a.exclusions(),
                        a.from(),
                        a.to(),
                        "Added dependency edge " + a.from() + " -> " + a.to()
                ));
                continue;
            }

            if (b != null && a == null) {
                if (!bothComplete) {
                    continue;
                }
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.RELATIONSHIP_CHANGED,
                        toVersionless(b.to()),
                        null,
                        null,
                        b.scope(),
                        null,
                        null,
                        null,
                        b.optional(),
                        null,
                        b.exclusions(),
                        List.of(),
                        b.from(),
                        b.to(),
                        "Removed dependency edge " + b.from() + " -> " + b.to()
                ));
                continue;
            }

            Set<String> beforeEx = new TreeSet<>(b.exclusions());
            Set<String> afterEx = new TreeSet<>(a.exclusions());
            if (!beforeEx.equals(afterEx)) {
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.EXCLUSION_CHANGED,
                        toVersionless(a.to()),
                        null,
                        null,
                        b.scope(),
                        a.scope(),
                        null,
                        null,
                        b.optional(),
                        a.optional(),
                        List.copyOf(beforeEx),
                        List.copyOf(afterEx),
                        a.from(),
                        a.to(),
                        "Exclusions changed on edge " + a.from() + " -> " + a.to()
                ));
            }
        }
    }

    private void compareUnresolved(
            ModuleGraphResponse before,
            ModuleGraphResponse after,
            List<DependencyChangeResponse> changes
    ) {
        Set<String> beforeUnresolved = new LinkedHashSet<>();
        if (before != null) {
            for (UnresolvedArtifactResponse u : before.unresolvedArtifacts()) {
                beforeUnresolved.add(u.coordinates());
            }
        }
        Set<String> afterUnresolved = new LinkedHashSet<>();
        if (after != null) {
            for (UnresolvedArtifactResponse u : after.unresolvedArtifacts()) {
                afterUnresolved.add(u.coordinates());
            }
        }

        for (String coords : new TreeSet<>(afterUnresolved)) {
            if (!beforeUnresolved.contains(coords)) {
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.NEWLY_UNRESOLVED,
                        toVersionless(coords),
                        null,
                        extractVersion(coords),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of(),
                        List.of(),
                        null,
                        coords,
                        "Artifact became unresolved: " + coords
                ));
            }
        }

        for (String coords : new TreeSet<>(beforeUnresolved)) {
            if (!afterUnresolved.contains(coords)) {
                changes.add(new DependencyChangeResponse(
                        DependencyChangeType.NEWLY_RESOLVED,
                        toVersionless(coords),
                        extractVersion(coords),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of(),
                        List.of(),
                        null,
                        coords,
                        "Previously unresolved artifact is no longer unresolved: " + coords
                ));
            }
        }
    }

    private Map<String, ModuleGraphResponse> indexModules(ContextGraphResponse context) {
        Map<String, ModuleGraphResponse> map = new LinkedHashMap<>();
        if (context == null) {
            return map;
        }
        for (ModuleGraphResponse module : context.moduleGraphs()) {
            map.put(module.sourceFile(), module);
        }
        return map;
    }

    private Map<String, GraphNodeResponse> indexNodes(ModuleGraphResponse module) {
        Map<String, GraphNodeResponse> map = new LinkedHashMap<>();
        if (module == null) {
            return map;
        }
        for (GraphNodeResponse node : module.nodes()) {
            String key = versionlessKey(node);
            map.putIfAbsent(key, node);
        }
        return map;
    }

    private Map<String, GraphEdgeResponse> indexEdges(ModuleGraphResponse module) {
        Map<String, GraphEdgeResponse> map = new LinkedHashMap<>();
        if (module == null) {
            return map;
        }
        for (GraphEdgeResponse edge : module.edges()) {
            String key = toVersionless(edge.from()) + "->" + toVersionless(edge.to());
            map.putIfAbsent(key, edge);
        }
        return map;
    }

    private String versionlessKey(GraphNodeResponse node) {
        return (node.classifier() == null || node.classifier().isEmpty())
                ? node.groupId() + ":" + node.artifactId() + ":" + node.extension()
                : node.groupId() + ":" + node.artifactId() + ":" + node.extension() + ":" + node.classifier();
    }

    private String toVersionless(String coords) {
        if (coords == null || coords.isBlank()) {
            return "";
        }
        int lastColon = coords.lastIndexOf(':');
        return lastColon > 0 ? coords.substring(0, lastColon) : coords;
    }

    private String extractVersion(String coords) {
        if (coords == null || coords.isBlank()) {
            return null;
        }
        int lastColon = coords.lastIndexOf(':');
        return lastColon > 0 && lastColon + 1 < coords.length()
                ? coords.substring(lastColon + 1)
                : null;
    }

    private String computeConfidence(String beforeStatus, String afterStatus) {
        if ("FAILED".equals(beforeStatus) || "FAILED".equals(afterStatus)) {
            return "UNAVAILABLE";
        }
        if ("COMPLETE".equals(beforeStatus) && "COMPLETE".equals(afterStatus)) {
            return "FULL";
        }
        return "PARTIAL";
    }

    private void sortChanges(List<DependencyChangeResponse> changes) {
        changes.sort(Comparator
                .comparing((DependencyChangeResponse c) -> c.changeType().name())
                .thenComparing(c -> Objects.toString(c.versionlessKey(), ""))
                .thenComparing(c -> Objects.toString(c.edgeFrom(), ""))
                .thenComparing(c -> Objects.toString(c.edgeTo(), ""))
                .thenComparing(c -> Objects.toString(c.detail(), "")));
    }

    private ContextGraphResponse toDto(ContextDependencyGraph graph) {
        var gen = graph.buildContext();
        var ctx = gen.context();
        OperatingSystemInput os = (ctx.osName() == null && ctx.osFamily() == null
                && ctx.osArch() == null && ctx.osVersion() == null)
                ? null
                : new OperatingSystemInput(ctx.osName(), ctx.osFamily(), ctx.osArch(), ctx.osVersion());

        List<ModuleGraphResponse> modules = graph.moduleGraphs().stream()
                .map(this::toModuleDto)
                .toList();

        String status;
        if (graph.complete()) {
            status = "COMPLETE";
        } else if (modules.stream().anyMatch(m -> "COMPLETE".equals(m.resolutionStatus())
                || "PARTIAL".equals(m.resolutionStatus()))) {
            status = "PARTIAL";
        } else {
            status = "FAILED";
        }

        return new ContextGraphResponse(
                gen.contextId(),
                ctx.jdkVersion(),
                os,
                ctx.userProperties(),
                gen.activeProfileIds(),
                gen.inactiveProfileIds(),
                graph.complete(),
                status,
                modules,
                graph.diagnostics().stream()
                        .map(d -> new DiagnosticResponse(d.sourceFile(), d.severity(), d.message()))
                        .toList()
        );
    }

    private ModuleGraphResponse toModuleDto(ModuleDependencyGraph module) {
        String status;
        if (module.complete()) {
            status = "COMPLETE";
        } else if (module.nodes().stream().anyMatch(DependencyGraphNode::resolved)) {
            status = "PARTIAL";
        } else {
            status = "FAILED";
        }
        return new ModuleGraphResponse(
                module.moduleCoordinates(),
                module.sourceFile(),
                module.complete(),
                status,
                module.nodes().stream().map(this::toNodeDto).toList(),
                module.edges().stream().map(this::toEdgeDto).toList(),
                List.of(),
                module.unresolvedArtifacts().stream().map(this::toUnresolvedDto).toList(),
                module.diagnostics().stream()
                        .map(d -> new DiagnosticResponse(d.sourceFile(), d.severity(), d.message()))
                        .toList()
        );
    }

    private GraphNodeResponse toNodeDto(DependencyGraphNode n) {
        return new GraphNodeResponse(
                n.id(),
                n.coordinate().groupId(),
                n.coordinate().artifactId(),
                n.coordinate().extension(),
                n.coordinate().classifier(),
                n.coordinate().version(),
                n.scope(),
                n.optional(),
                n.depth(),
                n.resolved(),
                n.paths(),
                n.managedByVersion()
        );
    }

    private GraphEdgeResponse toEdgeDto(DependencyGraphEdge e) {
        return new GraphEdgeResponse(
                e.from(),
                e.to(),
                e.scope(),
                e.optional(),
                e.exclusions(),
                e.declaredVersion(),
                e.mediated()
        );
    }

    private UnresolvedArtifactResponse toUnresolvedDto(UnresolvedArtifact u) {
        return new UnresolvedArtifactResponse(u.coordinates(), u.requestedBy(), u.reason());
    }
}
