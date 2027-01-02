package com.upgradeguard.dependency.graph;

import com.upgradeguard.impact.analyzer.ApiUsageAnalyzer;
import com.upgradeguard.impact.analyzer.JarApiMetadataExtractor;
import com.upgradeguard.impact.analyzer.SourceCodeAnalyzer;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.ApiFindingType;
import com.upgradeguard.impact.analyzer.dto.ArtifactApiMetadata;
import com.upgradeguard.impact.analyzer.dto.CompatibilityStatus;
import com.upgradeguard.impact.analyzer.dto.SourceCodeAnalysisResult;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.transfer.ArtifactNotFoundException;
import org.eclipse.aether.transfer.ArtifactTransferException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenArtifactResolutionTest {

    private final MavenDependencyGraphResolver resolver = new MavenDependencyGraphResolver();
    private final JarApiMetadataExtractor metadataExtractor = new JarApiMetadataExtractor();
    private final SourceCodeAnalyzer sourceAnalyzer = new SourceCodeAnalyzer();

    @TempDir
    Path tempDir;

    @Test
    void shouldResolveExistingLocalJarAndCacheExtractedMetadata() throws Exception {
        Path localRepo = tempDir.resolve("m2-local");
        Path jarPath = installCompiledJar(localRepo, "com.cache", "lib", "1.0",
                "com/cache/Util.java",
                "package com.cache; public class Util { public void ping() {} }");

        ArtifactCoordinate coord = new ArtifactCoordinate("com.cache", "lib", "jar", "", "1.0");
        ArtifactResolutionResult result = resolver.resolveArtifact(coord, MavenResolverConfiguration.offline(localRepo));

        assertTrue(result.isResolved());
        assertEquals(ArtifactResolutionStatus.RESOLVED_LOCAL, result.status());
        assertTrue(result.cachedLocally());
        assertEquals(ArtifactResolutionFailureCategory.NONE, result.failureCategory());
        assertEquals(jarPath.toAbsolutePath().normalize(), result.resolvedPath());

        metadataExtractor.clearCache();
        ArtifactApiMetadata first = metadataExtractor.extractFromJar(result.resolvedPath(), "com.cache", "lib", "1.0");
        ArtifactApiMetadata second = metadataExtractor.extractFromJar(result.resolvedPath(), "com.cache", "lib", "1.0");
        assertEquals(1, metadataExtractor.cacheSize());
        assertSame(first, second);
    }

    @Test
    void shouldRejectCorruptedEmptyUnsupportedAndInvalidArtifacts() throws IOException {
        Path localRepo = tempDir.resolve("m2-bad");
        Path badJar = localRepo.resolve("com/bad/corrupt/1.0/corrupt-1.0.jar");
        Files.createDirectories(badJar.getParent());
        Files.writeString(badJar, "not-a-valid-zip-jar");

        ArtifactResolutionResult corruptRes = resolver.resolveArtifact(
                new ArtifactCoordinate("com.bad", "corrupt", "jar", "", "1.0"),
                MavenResolverConfiguration.offline(localRepo)
        );
        assertFalse(corruptRes.isResolved());
        assertEquals(ArtifactResolutionFailureCategory.CORRUPTED_JAR, corruptRes.failureCategory());

        ArtifactResolutionResult emptyCoordRes = resolver.resolveArtifact(
                new ArtifactCoordinate("", "lib", "jar", "", "1.0"),
                MavenResolverConfiguration.offline(localRepo)
        );
        assertFalse(emptyCoordRes.isResolved());
        assertEquals(ArtifactResolutionFailureCategory.INVALID_ARTIFACT, emptyCoordRes.failureCategory());

        ArtifactResolutionResult unsupportedRes = resolver.resolveArtifact(
                new ArtifactCoordinate("com.bad", "native", "so", "", "1.0"),
                MavenResolverConfiguration.offline(localRepo)
        );
        assertFalse(unsupportedRes.isResolved());
        assertEquals(ArtifactResolutionFailureCategory.UNSUPPORTED_FORMAT, unsupportedRes.failureCategory());
    }

    @Test
    void shouldReturnOfflineMissingAndContinueAnalyzingOtherDependencies() throws Exception {
        Path localRepo = tempDir.resolve("m2-offline");
        installCompiledJar(localRepo, "com.ok", "good", "1.0",
                "com/ok/Good.java",
                "package com.ok; public class Good { public Good() {} public void oldCall() {} }");
        installCompiledJar(localRepo, "com.ok", "good", "2.0",
                "com/ok/Good.java",
                "package com.ok; public class Good { public Good() {} public void newCall() {} }");

        ArtifactResolutionResult missing = resolver.resolveArtifact(
                new ArtifactCoordinate("com.missing", "absent", "jar", "", "1.0"),
                MavenResolverConfiguration.offline(localRepo)
        );
        assertFalse(missing.isResolved());
        assertEquals(ArtifactResolutionFailureCategory.OFFLINE_MISSING, missing.failureCategory());
        assertNull(missing.resolvedPath());

        Path projectDir = tempDir.resolve("proj-offline");
        Path pkg = projectDir.resolve("src/main/java/com/app");
        Files.createDirectories(pkg);
        Files.writeString(pkg.resolve("App.java"), """
                package com.app;
                import com.ok.Good;
                public class App {
                    public void run() {
                        Good g = new Good();
                        g.oldCall();
                    }
                }
                """);
        SourceCodeAnalysisResult src = sourceAnalyzer.analyzeProject(projectDir);

        ApiUsageAnalyzer analyzer = new ApiUsageAnalyzer(metadataExtractor, resolver);
        ApiCompatibilityAnalysisResult result = analyzer.analyze(
                src,
                List.of(
                        new ApiUsageAnalyzer.DependencyVersionChange("com.missing", "absent", "1.0", "2.0"),
                        new ApiUsageAnalyzer.DependencyVersionChange("com.ok", "good", "1.0", "2.0")
                ),
                MavenResolverConfiguration.offline(localRepo)
        );

        assertEquals("PARTIAL", result.status());
        assertEquals(1, result.confirmedBreakingCount());
        assertEquals(1, result.insufficientEvidenceCount());
        assertTrue(result.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.METHOD_REMOVED
                        && f.compatibilityStatus() == CompatibilityStatus.CONFIRMED_BREAKING_CHANGE));
        assertTrue(result.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.INSUFFICIENT_METADATA
                        && f.confidenceLevel() == ConfidenceLevel.UNKNOWN));
        assertTrue(result.diagnostics().stream().anyMatch(d ->
                d.message().contains("OFFLINE_MISSING")));
    }

    @Test
    void shouldDownloadFromRemoteRepositoryCacheLocallyAndReuseOnSecondCall() throws Exception {
        Path localRepo = tempDir.resolve("m2-cache-empty");
        Path remoteRepo = tempDir.resolve("m2-remote-file");
        Files.createDirectories(localRepo);

        installCompiledJar(remoteRepo, "com.remote", "rlib", "1.0",
                "com/remote/Service.java",
                "package com.remote; public class Service { public Service() {} public String fetch() { return \"ok\"; } }");
        installCompiledJar(remoteRepo, "com.remote", "rlib", "2.0",
                "com/remote/Service.java",
                "package com.remote; public class Service { public Service() {} public String load() { return \"ok\"; } }");

        MavenResolverConfiguration onlineConfig = new MavenResolverConfiguration(
                localRepo,
                List.of(new MavenResolverConfiguration.RemoteRepositoryConfig(
                        "test-file-remote",
                        "default",
                        remoteRepo.toUri().toString()
                )),
                false
        );

        ArtifactCoordinate v1Coord = new ArtifactCoordinate("com.remote", "rlib", "jar", "", "1.0");
        ArtifactResolutionResult first = resolver.resolveArtifact(v1Coord, onlineConfig);
        assertTrue(first.isResolved());
        assertEquals(ArtifactResolutionStatus.RESOLVED_REMOTE, first.status());
        assertFalse(first.cachedLocally());
        assertNotNull(first.resolvedPath());
        assertTrue(Files.isRegularFile(first.resolvedPath()));

        // Second call must hit local cache immediately.
        ArtifactResolutionResult second = resolver.resolveArtifact(v1Coord, onlineConfig);
        assertTrue(second.isResolved());
        assertEquals(ArtifactResolutionStatus.RESOLVED_LOCAL, second.status());
        assertTrue(second.cachedLocally());

        // Missing artifact on remote must fail with NOT_FOUND (no version substitution).
        ArtifactResolutionResult absent = resolver.resolveArtifact(
                new ArtifactCoordinate("com.remote", "rlib", "jar", "", "9.9.9"),
                onlineConfig
        );
        assertFalse(absent.isResolved());
        assertEquals(ArtifactResolutionFailureCategory.NOT_FOUND, absent.failureCategory());

        // End-to-end ApiUsageAnalyzer resolves upgraded v2.0 automatically from remote repo!
        Path projectDir = tempDir.resolve("proj-online");
        Path pkg = projectDir.resolve("src/main/java/com/app");
        Files.createDirectories(pkg);
        Files.writeString(pkg.resolve("Client.java"), """
                package com.app;
                import com.remote.Service;
                public class Client {
                    public String call() {
                        Service s = new Service();
                        return s.fetch();
                    }
                }
                """);
        SourceCodeAnalysisResult src = sourceAnalyzer.analyzeProject(projectDir);

        ApiUsageAnalyzer analyzer = new ApiUsageAnalyzer(metadataExtractor, resolver);
        ApiCompatibilityAnalysisResult apiResult = analyzer.analyze(
                src,
                List.of(new ApiUsageAnalyzer.DependencyVersionChange("com.remote", "rlib", "1.0", "2.0")),
                onlineConfig
        );

        assertEquals("COMPLETED", apiResult.status());
        assertEquals(1, apiResult.confirmedBreakingCount());
        assertTrue(apiResult.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.METHOD_REMOVED
                        && "com.remote.Service".equals(f.affectedClass())
                        && f.affectedMember().startsWith("fetch(")));
    }

    @Test
    void shouldFailWithRepositoryUnavailableWhenOnlineHasNoRepositories() throws IOException {
        Path localRepo = tempDir.resolve("m2-norepo");
        Files.createDirectories(localRepo);
        MavenResolverConfiguration emptyOnline = new MavenResolverConfiguration(localRepo, List.of(), false);

        ArtifactResolutionResult res = resolver.resolveArtifact(
                new ArtifactCoordinate("com.none", "lib", "jar", "", "1.0"),
                emptyOnline
        );
        assertFalse(res.isResolved());
        assertEquals(ArtifactResolutionFailureCategory.REPOSITORY_UNAVAILABLE, res.failureCategory());
    }

    @Test
    void shouldClassifyMissingArtifactAsNotFoundEvenWhenRemotePathContainsHttpStatusDigits() throws IOException {
        Path localRepo = tempDir.resolve("m2-cache-status-digits");
        Path remoteRepo = tempDir.resolve("m2-remote-401-403-500-502-503-504");
        Files.createDirectories(localRepo);
        Files.createDirectories(remoteRepo);

        MavenResolverConfiguration onlineConfig = new MavenResolverConfiguration(
                localRepo,
                List.of(new MavenResolverConfiguration.RemoteRepositoryConfig(
                        "test-status-digits",
                        "default",
                        remoteRepo.toUri().toString()
                )),
                false
        );

        ArtifactResolutionResult absent = resolver.resolveArtifact(
                new ArtifactCoordinate("com.remote", "rlib", "jar", "", "9.9.9"),
                onlineConfig
        );
        assertFalse(absent.isResolved());
        assertEquals(ArtifactResolutionFailureCategory.NOT_FOUND, absent.failureCategory());
    }

    @Test
    void shouldClassifyTransferStatusCodesAccuratelyWithoutMatchingPathDigits() {
        DefaultArtifact artifact = new DefaultArtifact("com.example:lib:jar:1.0");
        RemoteRepository repo = new RemoteRepository.Builder("central", "default", "https://repo.example.com").build();

        ArtifactNotFoundException notFoundWithPathDigits = new ArtifactNotFoundException(
                artifact, repo,
                "Could not find artifact com.example:lib:jar:1.0 in test (file:///tmp/junit-503401403500/repo/)"
        );
        assertEquals(
                ArtifactResolutionFailureCategory.NOT_FOUND,
                resolver.classifyResolutionFailure(wrap(notFoundWithPathDigits))
        );

        ArtifactTransferException unavailable = new ArtifactTransferException(
                artifact, repo,
                "Could not transfer artifact com.example:lib:jar:1.0 from/to central: status code: 503, reason phrase: Service Unavailable"
        );
        assertEquals(
                ArtifactResolutionFailureCategory.REPOSITORY_UNAVAILABLE,
                resolver.classifyResolutionFailure(wrap(unavailable))
        );

        ArtifactTransferException authFailed = new ArtifactTransferException(
                artifact, repo,
                "Could not transfer artifact com.example:lib:jar:1.0 from/to central: HTTP Status: 401 Unauthorized"
        );
        assertEquals(
                ArtifactResolutionFailureCategory.AUTHENTICATION_FAILED,
                resolver.classifyResolutionFailure(wrap(authFailed))
        );

        ArtifactTransferException transferWithPathDigitsOnly = new ArtifactTransferException(
                artifact, repo,
                "Could not transfer artifact com.example:lib:jar:1.503.0 from/to test (file:///tmp/junit-502504/repo/)"
        );
        assertEquals(
                ArtifactResolutionFailureCategory.UNKNOWN,
                resolver.classifyResolutionFailure(wrap(transferWithPathDigitsOnly))
        );
    }

    private static ArtifactResolutionException wrap(Throwable cause) {
        return new ArtifactResolutionException(List.<ArtifactResult>of(), "Resolution failed", cause);
    }

    private Path installCompiledJar(
            Path repoRoot,
            String groupId,
            String artifactId,
            String version,
            String relJavaPath,
            String source
    ) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "JDK javac compiler is required for this test");

        Path work = tempDir.resolve("build-" + System.nanoTime());
        Path srcFile = work.resolve("src").resolve(relJavaPath);
        Path classesDir = work.resolve("classes");
        Files.createDirectories(srcFile.getParent());
        Files.createDirectories(classesDir);
        Files.writeString(srcFile, source);

        int exit = compiler.run(null, null, null, "-d", classesDir.toString(), srcFile.toString());
        assertEquals(0, exit);

        Path jarPath = repoRoot
                .resolve(groupId.replace('.', '/'))
                .resolve(artifactId)
                .resolve(version)
                .resolve(artifactId + "-" + version + ".jar");
        Files.createDirectories(jarPath.getParent());
        try (OutputStream fos = Files.newOutputStream(jarPath);
             JarOutputStream jos = new JarOutputStream(fos)) {
            Files.walk(classesDir).filter(Files::isRegularFile).forEach(p -> {
                try {
                    String entry = classesDir.relativize(p).toString().replace('\\', '/');
                    jos.putNextEntry(new JarEntry(entry));
                    jos.write(Files.readAllBytes(p));
                    jos.closeEntry();
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
        return jarPath;
    }
}
