
package com.upgradeguard.dependency.discovery;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.Parent;
import org.apache.maven.model.Repository;
import org.apache.maven.model.building.FileModelSource;
import org.apache.maven.model.building.ModelSource;
import org.apache.maven.model.resolution.ModelResolver;
import org.apache.maven.model.resolution.UnresolvableModelException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class MavenCentralModelResolver
        implements ModelResolver, AutoCloseable {

    private static final String CENTRAL_URL =
            "https://repo.maven.apache.org/maven2/";

    private static final int MAX_POM_SIZE = 5 * 1024 * 1024;

    private final HttpClient httpClient;

    private final List<Path> temporaryFiles;

    public MavenCentralModelResolver() {
        this(new ArrayList<>());
    }

    private MavenCentralModelResolver(List<Path> temporaryFiles) {

        this.temporaryFiles = temporaryFiles;

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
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

            String groupPath = groupId.replace('.', '/');

            String pomPath = groupPath + "/"
                    + artifactId + "/"
                    + version + "/"
                    + artifactId + "-"
                    + version + ".pom";

            URI uri = URI.create(CENTRAL_URL + pomPath);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/xml")
                    .GET()
                    .build();

            HttpResponse<InputStream> response =
                    httpClient.send(
                            request,
                            HttpResponse.BodyHandlers.ofInputStream()
                    );

            try (InputStream input = response.body()) {

                if (response.statusCode() != 200) {
                    throw new IOException(
                            "Maven Central returned HTTP "
                                    + response.statusCode()
                    );
                }

                byte[] content = readLimited(input);

                Path temporaryFile = Files.createTempFile(
                        "upgradeguard-parent-",
                        ".pom"
                );

                Files.write(temporaryFile, content);

                temporaryFiles.add(temporaryFile);

                return new FileModelSource(temporaryFile.toFile());
            }

        } catch (Exception e) {

            throw new UnresolvableModelException(
                    "Unable to resolve Maven model from Maven Central: "
                            + groupId + ":" + artifactId + ":" + version,
                    groupId,
                    artifactId,
                    version,
                    e
            );
        }
    }

    @Override
    public ModelSource resolveModel(Parent parent)
            throws UnresolvableModelException {

        return resolveModel(
                parent.getGroupId(),
                parent.getArtifactId(),
                parent.getVersion()
        );
    }

    @Override
    public ModelSource resolveModel(Dependency dependency)
            throws UnresolvableModelException {

        return resolveModel(
                dependency.getGroupId(),
                dependency.getArtifactId(),
                dependency.getVersion()
        );
    }

    @Override
    public void addRepository(Repository repository) {
        // External repositories declared in downloaded POMs
        // are intentionally not supported yet.
    }

    @Override
    public void addRepository(
            Repository repository,
            boolean replace
    ) {
        // Maven Central is the only supported repository for now.
    }

    @Override
    public ModelResolver newCopy() {
        return new MavenCentralModelResolver(temporaryFiles);
    }

    private void validateCoordinate(String value) {

        if (value == null
                || !value.matches("[A-Za-z0-9_.-]+")) {

            throw new IllegalArgumentException(
                    "Invalid Maven coordinate: " + value
            );
        }
    }

    private byte[] readLimited(InputStream input)
            throws IOException {

        ByteArrayOutputStream output =
                new ByteArrayOutputStream();

        byte[] buffer = new byte[8192];

        int totalBytes = 0;
        int bytesRead;

        while ((bytesRead = input.read(buffer)) != -1) {

            totalBytes += bytesRead;

            if (totalBytes > MAX_POM_SIZE) {
                throw new IOException(
                        "POM exceeds maximum allowed size"
                );
            }

            output.write(buffer, 0, bytesRead);
        }

        return output.toByteArray();
    }

    @Override
    public void close() {

        for (Path file : temporaryFiles) {

            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                file.toFile().deleteOnExit();
            }
        }

        temporaryFiles.clear();
    }
}
