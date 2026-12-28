package com.upgradeguard.dependency.graph;

import com.upgradeguard.dependency.discovery.BuildContextGenerationResult;
import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.DiscoveryDiagnostic;
import com.upgradeguard.dependency.discovery.EffectiveModelBundle;
import com.upgradeguard.dependency.discovery.GeneratedBuildContext;
import com.upgradeguard.dependency.discovery.MavenBuildContextGenerator;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.dependency.discovery.MavenProfileDefinition;
import com.upgradeguard.dependency.discovery.MavenProfileDiscovery;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Service
public class ContextDependencyGraphService {

    private final MavenProfileDiscovery profileDiscovery;
    private final MavenBuildContextGenerator contextGenerator;
    private final MavenEffectiveModelBuilder effectiveModelBuilder;
    private final MavenDependencyGraphResolver graphResolver;

    public ContextDependencyGraphService(
            MavenProfileDiscovery profileDiscovery,
            MavenBuildContextGenerator contextGenerator,
            MavenEffectiveModelBuilder effectiveModelBuilder,
            MavenDependencyGraphResolver graphResolver
    ) {
        this.profileDiscovery = profileDiscovery;
        this.contextGenerator = contextGenerator;
        this.effectiveModelBuilder = effectiveModelBuilder;
        this.graphResolver = graphResolver;
    }

    public BuildContextGenerationResult generateContexts(
            List<BuildFileContent> buildFiles,
            Path projectDirectory,
            int maxContexts
    ) throws IOException {
        List<MavenProfileDefinition> profiles =
                profileDiscovery.discover(buildFiles);
        return contextGenerator.generate(
                profiles,
                projectDirectory,
                maxContexts
        );
    }

    public ContextDependencyGraph resolveGraphForContext(
            List<BuildFileContent> buildFiles,
            GeneratedBuildContext generatedContext,
            MavenResolverConfiguration resolverConfiguration
    ) throws IOException {
        Path localRepoOverride = resolverConfiguration != null
                && resolverConfiguration.offline()
                ? resolverConfiguration.localRepositoryPath()
                : null;
        List<EffectiveModelBundle> bundles =
                effectiveModelBuilder.buildEffectiveModels(
                        buildFiles,
                        generatedContext.context(),
                        localRepoOverride
                );

        List<ModuleDependencyGraph> moduleGraphs = new ArrayList<>();
        List<DiscoveryDiagnostic> diagnostics = new ArrayList<>();

        for (EffectiveModelBundle bundle : bundles) {
            ModuleDependencyGraph graph = graphResolver.resolveModule(
                    bundle,
                    generatedContext.context(),
                    resolverConfiguration
            );
            moduleGraphs.add(graph);
            diagnostics.addAll(graph.diagnostics());
        }

        boolean complete = moduleGraphs.stream()
                .allMatch(ModuleDependencyGraph::complete);

        return new ContextDependencyGraph(
                generatedContext,
                List.copyOf(moduleGraphs),
                List.copyOf(diagnostics),
                complete
        );
    }

    public List<ContextDependencyGraph> resolveAllContextGraphs(
            List<BuildFileContent> buildFiles,
            Path projectDirectory,
            int maxContexts,
            MavenResolverConfiguration resolverConfiguration
    ) throws IOException {
        BuildContextGenerationResult generationResult =
                generateContexts(buildFiles, projectDirectory, maxContexts);

        List<ContextDependencyGraph> graphs = new ArrayList<>();
        for (GeneratedBuildContext context : generationResult.contexts()) {
            graphs.add(resolveGraphForContext(
                    buildFiles,
                    context,
                    resolverConfiguration
            ));
        }
        return List.copyOf(graphs);
    }
}
