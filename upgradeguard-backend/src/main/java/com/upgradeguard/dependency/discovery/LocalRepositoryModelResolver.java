package com.upgradeguard.dependency.discovery;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.Parent;
import org.apache.maven.model.Repository;
import org.apache.maven.model.building.FileModelSource;
import org.apache.maven.model.building.ModelSource;
import org.apache.maven.model.resolution.ModelResolver;
import org.apache.maven.model.resolution.UnresolvableModelException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Offline {@link ModelResolver} backed exclusively by a local Maven repository directory.
 * Performs no network requests and rejects invalid coordinates or path traversal.
 */
public class LocalRepositoryModelResolver implements ModelResolver, AutoCloseable {

    private final Path localRepositoryRoot;

    public LocalRepositoryModelResolver(Path localRepositoryRoot) {
        this.localRepositoryRoot = Objects.requireNonNull(
                localRepositoryRoot,
                "localRepositoryRoot must not be null"
        ).toAbsolutePath().normalize();
    }

    @Override
    public ModelSource resolveModel(
            String groupId,
            String artifactId,
            String version
    ) throws UnresolvableModelException {
        try {
            validateCoordinate(groupId);
            validateCoordinate(artifactId);
            validateCoordinate(version);

            Path pomPath = localRepositoryRoot
                    .resolve(groupId.replace('.', '/'))
                    .resolve(artifactId)
                    .resolve(version)
                    .resolve(artifactId + "-" + version + ".pom")
                    .normalize();

            if (!pomPath.startsWith(localRepositoryRoot)) {
                throw new IllegalArgumentException(
                        "Resolved POM path escapes local repository root: " + pomPath
                );
            }

            if (!Files.isRegularFile(pomPath)) {
                throw new UnresolvableModelException(
                        "Maven model not found in local repository: "
                                + groupId + ":" + artifactId + ":" + version,
                        groupId,
                        artifactId,
                        version
                );
            }

            return new FileModelSource(pomPath.toFile());
        } catch (UnresolvableModelException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new UnresolvableModelException(
                    "Unable to resolve Maven model from local repository: "
                            + groupId + ":" + artifactId + ":" + version,
                    groupId,
                    artifactId,
                    version,
                    e
            );
        }
    }

    @Override
    public ModelSource resolveModel(Parent parent) throws UnresolvableModelException {
        return resolveModel(parent.getGroupId(), parent.getArtifactId(), parent.getVersion());
    }

    @Override
    public ModelSource resolveModel(Dependency dependency) throws UnresolvableModelException {
        return resolveModel(dependency.getGroupId(), dependency.getArtifactId(), dependency.getVersion());
    }

    @Override
    public void addRepository(Repository repository) {
        // Offline local repository resolver intentionally ignores remote repositories.
    }

    @Override
    public void addRepository(Repository repository, boolean replace) {
        // Offline local repository resolver intentionally ignores remote repositories.
    }

    @Override
    public ModelResolver newCopy() {
        return new LocalRepositoryModelResolver(localRepositoryRoot);
    }

    private void validateCoordinate(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("Invalid Maven coordinate: " + value);
        }
    }

    @Override
    public void close() {
        // No temporary resources created.
    }
}
