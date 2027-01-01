package com.upgradeguard.dependency.graph;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates structural invariants of a {@link ModuleDependencyGraph} or
 * {@link ContextDependencyGraph}: stable non-blank node identifiers, no
 * duplicate nodes, no negative depths, no missing edge references (allowing
 * the module's own {@code moduleCoordinates} as the implicit root source),
 * no self-loop edges, and no duplicate edges.
 */
public final class DependencyGraphValidator {

    private DependencyGraphValidator() {
    }

    public static List<String> validate(ModuleDependencyGraph graph) {
        List<String> errors = new ArrayList<>();
        if (graph == null) {
            errors.add("ModuleDependencyGraph must not be null.");
            return List.copyOf(errors);
        }

        Set<String> nodeIds = new HashSet<>();
        for (DependencyGraphNode node : graph.nodes()) {
            if (node == null) {
                errors.add("Graph contains a null node.");
                continue;
            }
            if (node.id() == null || node.id().isBlank()) {
                errors.add("Node ID must not be blank.");
                continue;
            }
            if (node.coordinate() == null) {
                errors.add("Node '" + node.id() + "' is missing Maven coordinate.");
            } else {
                if (node.coordinate().groupId() == null || node.coordinate().groupId().isBlank()) {
                    errors.add("Node '" + node.id() + "' is missing groupId.");
                }
                if (node.coordinate().artifactId() == null || node.coordinate().artifactId().isBlank()) {
                    errors.add("Node '" + node.id() + "' is missing artifactId.");
                }
            }
            if (node.depth() < 0) {
                errors.add("Node '" + node.id() + "' has negative depth: " + node.depth());
            }
            if (!nodeIds.add(node.stableId())) {
                errors.add("Duplicate node ID detected: '" + node.stableId() + "'.");
            }
        }

        String rootCoords = graph.moduleCoordinates();
        Set<String> edgeKeys = new HashSet<>();
        for (DependencyGraphEdge edge : graph.edges()) {
            if (edge == null) {
                errors.add("Graph contains a null edge.");
                continue;
            }
            if (edge.from() == null || edge.from().isBlank()) {
                errors.add("Edge 'from' reference must not be blank.");
                continue;
            }
            if (edge.to() == null || edge.to().isBlank()) {
                errors.add("Edge 'to' reference must not be blank.");
                continue;
            }
            if (edge.from().equals(edge.to())) {
                errors.add("Self-loop edge detected on '" + edge.from() + "'.");
            }
            boolean validFrom = nodeIds.contains(edge.from())
                    || (rootCoords != null && rootCoords.equals(edge.from()));
            if (!validFrom) {
                errors.add("Edge references missing source node '" + edge.from() + "'.");
            }
            if (!nodeIds.contains(edge.to())) {
                errors.add("Edge references missing target node '" + edge.to() + "'.");
            }
            if (!edgeKeys.add(edge.canonicalKey())) {
                errors.add("Duplicate edge detected: '" + edge.canonicalKey() + "'.");
            }
        }

        return List.copyOf(errors);
    }

    public static List<String> validate(ContextDependencyGraph contextGraph) {
        List<String> errors = new ArrayList<>();
        if (contextGraph == null) {
            errors.add("ContextDependencyGraph must not be null.");
            return List.copyOf(errors);
        }
        Set<String> seenModules = new HashSet<>();
        for (ModuleDependencyGraph module : contextGraph.moduleGraphs()) {
            if (module == null) {
                errors.add("ContextDependencyGraph contains a null module graph.");
                continue;
            }
            String moduleKey = module.sourceFile() + "::" + module.moduleCoordinates();
            if (!seenModules.add(moduleKey)) {
                errors.add("Duplicate module graph detected: '" + moduleKey + "'.");
            }
            for (String moduleError : validate(module)) {
                errors.add("[" + module.sourceFile() + "] " + moduleError);
            }
        }
        return List.copyOf(errors);
    }

    public static void validateOrThrow(ModuleDependencyGraph graph) {
        List<String> errors = validate(graph);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(
                    "Invalid ModuleDependencyGraph: " + String.join("; ", errors)
            );
        }
    }

    public static void validateOrThrow(ContextDependencyGraph contextGraph) {
        List<String> errors = validate(contextGraph);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(
                    "Invalid ContextDependencyGraph: " + String.join("; ", errors)
            );
        }
    }
}
