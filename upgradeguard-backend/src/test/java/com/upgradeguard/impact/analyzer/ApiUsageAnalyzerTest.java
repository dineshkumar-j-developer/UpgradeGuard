package com.upgradeguard.impact.analyzer;

import com.upgradeguard.impact.analyzer.ApiUsageAnalyzer.DependencyApiPair;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.ApiFindingType;
import com.upgradeguard.impact.analyzer.dto.ArtifactApiMetadata;
import com.upgradeguard.impact.analyzer.dto.ClassApiMetadata;
import com.upgradeguard.impact.analyzer.dto.CompatibilityStatus;
import com.upgradeguard.impact.analyzer.dto.FieldApiMetadata;
import com.upgradeguard.impact.analyzer.dto.MethodApiMetadata;
import com.upgradeguard.impact.analyzer.dto.SourceCodeAnalysisResult;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiUsageAnalyzerTest {

    private final SourceCodeAnalyzer sourceAnalyzer = new SourceCodeAnalyzer();
    private final JarApiMetadataExtractor jarExtractor = new JarApiMetadataExtractor();
    private final ApiUsageAnalyzer apiAnalyzer = new ApiUsageAnalyzer(jarExtractor);

    @TempDir
    Path tempDir;

    @Test
    void shouldDetectCompatibleApiWhenClassAndMembersExistInBothVersions() throws IOException {
        SourceCodeAnalysisResult src = writeAndParse("""
                package com.app;
                import com.lib.Client;
                public class Service {
                    public void run() {
                        Client c = new Client("url");
                        c.send("msg");
                    }
                }
                """);

        ArtifactApiMetadata v1 = artifact("com.lib", "client", "1.0", Map.of(
                "com.lib.Client", classMeta("com.lib.Client", "java.lang.Object",
                        List.of(method("send", "(Ljava/lang/String;)V", 1)),
                        List.of(ctor("(Ljava/lang/String;)V", 1)),
                        List.of())
        ));
        ArtifactApiMetadata v2 = artifact("com.lib", "client", "2.0", Map.of(
                "com.lib.Client", classMeta("com.lib.Client", "java.lang.Object",
                        List.of(method("send", "(Ljava/lang/String;)V", 1)),
                        List.of(ctor("(Ljava/lang/String;)V", 1)),
                        List.of())
        ));

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyzeWithMetadata(
                src, List.of(new DependencyApiPair("com.lib", "client", "1.0", "2.0", v1, v2))
        );

        assertEquals("COMPLETED", result.status());
        assertEquals(0, result.confirmedBreakingCount());
        assertEquals(0, result.potentialBreakingCount());
        assertTrue(result.compatibleCount() > 0);
    }

    @Test
    void shouldDetectRemovedClassAndRelocatedClass() throws IOException {
        SourceCodeAnalysisResult src = writeAndParse("""
                package com.app;
                import com.lib.RemovedClient;
                import com.lib.OldService;
                public class Service {
                    private RemovedClient a;
                    private OldService b;
                }
                """);

        ArtifactApiMetadata v1 = artifact("com.lib", "lib", "1.0", Map.of(
                "com.lib.RemovedClient", classMeta("com.lib.RemovedClient", "java.lang.Object", List.of(), List.of(), List.of()),
                "com.lib.OldService", classMeta("com.lib.OldService", "java.lang.Object", List.of(), List.of(), List.of())
        ));
        ArtifactApiMetadata v2 = artifact("com.lib", "lib", "2.0", Map.of(
                "com.lib.v2.OldService", classMeta("com.lib.v2.OldService", "java.lang.Object", List.of(), List.of(), List.of())
        ));

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyzeWithMetadata(
                src, List.of(new DependencyApiPair("com.lib", "lib", "1.0", "2.0", v1, v2))
        );

        assertEquals(2, result.confirmedBreakingCount());
        assertTrue(result.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.CLASS_REMOVED
                        && "com.lib.RemovedClient".equals(f.affectedClass())
                        && f.compatibilityStatus() == CompatibilityStatus.CONFIRMED_BREAKING_CHANGE
                        && f.confidenceLevel() == ConfidenceLevel.HIGH));
        assertTrue(result.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.CLASS_RELOCATED
                        && "com.lib.OldService".equals(f.affectedClass())
                        && f.evidence().contains("relocatedCandidate=com.lib.v2.OldService")));
    }

    @Test
    void shouldDetectRemovedMethodConstructorAndField() throws IOException {
        SourceCodeAnalysisResult src = writeAndParse("""
                package com.app;
                import com.lib.Client;
                public class Service {
                    public void call() {
                        Client c = new Client("a", "b");
                        c.legacySend("x");
                        int t = Client.OLD_TIMEOUT;
                    }
                }
                """);

        ArtifactApiMetadata v1 = artifact("com.lib", "client", "1.0", Map.of(
                "com.lib.Client", classMeta("com.lib.Client", "java.lang.Object",
                        List.of(method("legacySend", "(Ljava/lang/String;)V", 1)),
                        List.of(ctor("(Ljava/lang/String;Ljava/lang/String;)V", 2)),
                        List.of(field("OLD_TIMEOUT", "I")))
        ));
        ArtifactApiMetadata v2 = artifact("com.lib", "client", "2.0", Map.of(
                "com.lib.Client", classMeta("com.lib.Client", "java.lang.Object",
                        List.of(method("send", "(Ljava/lang/String;)V", 1)),
                        List.of(ctor("(Ljava/lang/String;)V", 1)),
                        List.of(field("NEW_TIMEOUT", "I")))
        ));

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyzeWithMetadata(
                src, List.of(new DependencyApiPair("com.lib", "client", "1.0", "2.0", v1, v2))
        );

        assertEquals(3, result.confirmedBreakingCount());
        assertTrue(result.findings().stream().anyMatch(f -> f.findingType() == ApiFindingType.CONSTRUCTOR_REMOVED));
        assertTrue(result.findings().stream().anyMatch(f -> f.findingType() == ApiFindingType.METHOD_REMOVED));
        assertTrue(result.findings().stream().anyMatch(f -> f.findingType() == ApiFindingType.FIELD_REMOVED));
    }

    @Test
    void shouldReportPotentialBreakingChangeWhenSuperclassIsExternal() throws IOException {
        SourceCodeAnalysisResult src = writeAndParse("""
                package com.app;
                import com.lib.SubClient;
                public class Service {
                    public void call() {
                        SubClient c = new SubClient();
                        c.helper();
                    }
                }
                """);

        ArtifactApiMetadata v1 = artifact("com.lib", "client", "1.0", Map.of(
                "com.lib.SubClient", classMeta("com.lib.SubClient", "com.external.BaseClient",
                        List.of(method("helper", "()V", 0)),
                        List.of(ctor("()V", 0)),
                        List.of())
        ));
        ArtifactApiMetadata v2 = artifact("com.lib", "client", "2.0", Map.of(
                "com.lib.SubClient", classMeta("com.lib.SubClient", "com.external.BaseClient",
                        List.of(),
                        List.of(ctor("()V", 0)),
                        List.of())
        ));

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyzeWithMetadata(
                src, List.of(new DependencyApiPair("com.lib", "client", "1.0", "2.0", v1, v2))
        );

        assertEquals(0, result.confirmedBreakingCount());
        assertEquals(1, result.potentialBreakingCount());
        assertTrue(result.findings().stream().anyMatch(f ->
                f.compatibilityStatus() == CompatibilityStatus.POTENTIAL_BREAKING_CHANGE
                        && f.confidenceLevel() == ConfidenceLevel.MEDIUM));
    }

    @Test
    void shouldNotReportFalsePositiveForUnrelatedDependencyPackagesAndHandleIncompleteMetadata() throws IOException {
        SourceCodeAnalysisResult src = writeAndParse("""
                package com.app;
                import org.unrelated.Thing;
                public class Service {
                    private Thing t;
                }
                """);

        ArtifactApiMetadata v1 = artifact("com.lib", "lib", "1.0", Map.of(
                "com.lib.Client", classMeta("com.lib.Client", "java.lang.Object", List.of(), List.of(), List.of())
        ));
        ArtifactApiMetadata v2 = artifact("com.lib", "lib", "2.0", Map.of());

        ApiCompatibilityAnalysisResult unrelatedResult = apiAnalyzer.analyzeWithMetadata(
                src, List.of(new DependencyApiPair("com.lib", "lib", "1.0", "2.0", v1, v2))
        );
        assertEquals(0, unrelatedResult.confirmedBreakingCount());
        assertEquals(0, unrelatedResult.potentialBreakingCount());
        assertEquals(0, unrelatedResult.findings().size());

        ApiCompatibilityAnalysisResult missingMetaResult = apiAnalyzer.analyzeWithMetadata(
                src, List.of(new DependencyApiPair(
                        "com.lib", "missing", "1.0", "2.0",
                        ArtifactApiMetadata.unavailable("com.lib", "missing", "1.0", "JAR not found"),
                        ArtifactApiMetadata.unavailable("com.lib", "missing", "2.0", "JAR not found")
                ))
        );
        assertEquals("INSUFFICIENT_EVIDENCE", missingMetaResult.status());
        assertEquals(1, missingMetaResult.insufficientEvidenceCount());
        assertEquals(ConfidenceLevel.UNKNOWN, missingMetaResult.findings().get(0).confidenceLevel());
    }

    @Test
    void shouldExtractBytecodeMetadataFromRealCompiledJarFiles() throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            return; // Skip only if running on JRE without javac.
        }
        Path repoRoot = tempDir.resolve("m2");
        compileAndPackageJar(repoRoot, "com.demo", "demo-lib", "1.0",
                "com/demo/Greeter.java",
                """
                package com.demo;
                public class Greeter {
                    public Greeter(String prefix) {}
                    public String greet(String name) { return name; }
                }
                """);
        compileAndPackageJar(repoRoot, "com.demo", "demo-lib", "2.0",
                "com/demo/Greeter.java",
                """
                package com.demo;
                public class Greeter {
                    public Greeter(String prefix) {}
                    public String hello(String name) { return name; }
                }
                """);

        SourceCodeAnalysisResult src = writeAndParse("""
                package com.app;
                import com.demo.Greeter;
                public class App {
                    public String run() {
                        Greeter g = new Greeter("hi");
                        return g.greet("world");
                    }
                }
                """);

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyze(
                src,
                List.of(new ApiUsageAnalyzer.DependencyVersionChange("com.demo", "demo-lib", "1.0", "2.0")),
                repoRoot
        );

        assertEquals("COMPLETED", result.status());
        assertEquals(1, result.confirmedBreakingCount());
        assertTrue(result.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.METHOD_REMOVED
                        && "com.demo.Greeter".equals(f.affectedClass())
                        && f.affectedMember().startsWith("greet(")));
    }

    private SourceCodeAnalysisResult writeAndParse(String javaSource) throws IOException {
        Path project = tempDir.resolve("proj-" + System.nanoTime());
        Path pkg = project.resolve("src/main/java/com/app");
        Files.createDirectories(pkg);
        Files.writeString(pkg.resolve("Sample.java"), javaSource);
        return sourceAnalyzer.analyzeProject(project);
    }

    private void compileAndPackageJar(
            Path repoRoot,
            String groupId,
            String artifactId,
            String version,
            String relJavaPath,
            String source
    ) throws IOException {
        Path work = tempDir.resolve("build-" + artifactId + "-" + version);
        Path srcFile = work.resolve("src").resolve(relJavaPath);
        Path classesDir = work.resolve("classes");
        Files.createDirectories(srcFile.getParent());
        Files.createDirectories(classesDir);
        Files.writeString(srcFile, source);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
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
            Files.walk(classesDir)
                    .filter(Files::isRegularFile)
                    .forEach(p -> {
                        try {
                            String entryName = classesDir.relativize(p).toString().replace('\\', '/');
                            jos.putNextEntry(new JarEntry(entryName));
                            jos.write(Files.readAllBytes(p));
                            jos.closeEntry();
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
        }
    }

    private static ArtifactApiMetadata artifact(String groupId, String artifactId, String version, Map<String, ClassApiMetadata> classes) {
        Set<String> pkgs = classes.values().stream()
                .map(ClassApiMetadata::packageName)
                .filter(p -> !p.isEmpty())
                .collect(java.util.stream.Collectors.toSet());
        return new ArtifactApiMetadata(groupId, artifactId, version, "/fake.jar", true, classes, pkgs, null);
    }

    private static ClassApiMetadata classMeta(
            String fqcn,
            String superClass,
            List<MethodApiMetadata> methods,
            List<MethodApiMetadata> ctors,
            List<FieldApiMetadata> fields
    ) {
        int lastDot = fqcn.lastIndexOf('.');
        String pkg = lastDot > 0 ? fqcn.substring(0, lastDot) : "";
        String simple = lastDot >= 0 ? fqcn.substring(lastDot + 1) : fqcn;
        return new ClassApiMetadata(fqcn, pkg, simple, 0x0001, superClass, List.of(), methods, ctors, fields,
                true, false, false, false, false);
    }

    private static MethodApiMetadata method(String name, String desc, int params) {
        return new MethodApiMetadata(name, desc, params, 0x0001, true, false, false, false);
    }

    private static MethodApiMetadata ctor(String desc, int params) {
        return new MethodApiMetadata("<init>", desc, params, 0x0001, true, false, false, false);
    }

    private static FieldApiMetadata field(String name, String desc) {
        return new FieldApiMetadata(name, desc, 0x0009, true, false, true, false);
    }
}
