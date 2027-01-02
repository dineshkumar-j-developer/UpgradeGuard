package com.upgradeguard.impact.analyzer;

import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.ApiFindingType;
import com.upgradeguard.impact.analyzer.dto.CompatibilityStatus;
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
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real-JAR accuracy regression tests for type-aware overload resolution,
 * varargs/arrays, inheritance/interfaces, static/instance flips, return types,
 * visibility reduction, and honest INSUFFICIENT_EVIDENCE handling.
 */
class ApiUsageAnalyzerAccuracyTest {

    private final SourceCodeAnalyzer sourceAnalyzer = new SourceCodeAnalyzer();
    private final JarApiMetadataExtractor jarExtractor = new JarApiMetadataExtractor();
    private final ApiUsageAnalyzer apiAnalyzer = new ApiUsageAnalyzer(jarExtractor);

    @TempDir
    Path tempDir;

    @Test
    void detectsOverloadParameterTypeMismatchAndCompatibleNewOverload() throws Exception {
        Path repo = tempDir.resolve("m2-overload");
        compileJar(repo, "com.acc", "ov-lib", "1.0", Map.of(
                "com/acc/Processor.java", """
                        package com.acc;
                        public class Processor {
                            public Processor(String name) {}
                            public Processor(int code) {}
                            public void process(String input) {}
                            public void process(int count) {}
                        }
                        """
        ));
        compileJar(repo, "com.acc", "ov-lib", "2.0", Map.of(
                "com/acc/Processor.java", """
                        package com.acc;
                        public class Processor {
                            public Processor(int code) {}
                            public void process(Integer count) {}
                            public void process(int count, boolean flag) {}
                        }
                        """
        ));

        SourceCodeAnalysisResult src = parseProject("""
                package com.app;
                import com.acc.Processor;
                public class UseOverload {
                    public void run() {
                        Processor p = new Processor("alpha");
                        p.process("hello");
                        p.process(42);
                    }
                }
                """);

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyze(
                src, List.of(new ApiUsageAnalyzer.DependencyVersionChange("com.acc", "ov-lib", "1.0", "2.0")), repo
        );

        assertEquals("COMPLETED", result.status());
        assertEquals(2, result.confirmedBreakingCount());
        assertTrue(result.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.CONSTRUCTOR_REMOVED
                        && f.evidence().contains("reason=PARAMETER_TYPE_MISMATCH")));
        assertTrue(result.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.METHOD_REMOVED
                        && f.evidence().contains("reason=PARAMETER_TYPE_MISMATCH")));
        // int -> Integer boxing overload remains compatible
        assertTrue(result.findings().stream().anyMatch(f ->
                f.compatibilityStatus() == CompatibilityStatus.COMPATIBLE
                        && f.affectedMember() != null && f.affectedMember().contains("int")));
    }

    @Test
    void handlesVarargsAndArrayParametersAccurately() throws Exception {
        Path repo = tempDir.resolve("m2-varargs");
        compileJar(repo, "com.acc", "va-lib", "1.0", Map.of(
                "com/acc/Formatter.java", """
                        package com.acc;
                        public class Formatter {
                            public String join(String... parts) { return ""; }
                            public void consume(String[] items) {}
                        }
                        """
        ));
        compileJar(repo, "com.acc", "va-lib", "2.0", Map.of(
                "com/acc/Formatter.java", """
                        package com.acc;
                        public class Formatter {
                            public String join(String... parts) { return ""; }
                            public void consume(int[] items) {}
                        }
                        """
        ));

        SourceCodeAnalysisResult src = parseProject("""
                package com.app;
                import com.acc.Formatter;
                public class UseVarargs {
                    public void run() {
                        Formatter f = new Formatter();
                        String[] arr = new String[]{"a", "b"};
                        f.join();
                        f.join("a", "b");
                        f.join(arr);
                        f.consume(arr);
                    }
                }
                """);

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyze(
                src, List.of(new ApiUsageAnalyzer.DependencyVersionChange("com.acc", "va-lib", "1.0", "2.0")), repo
        );

        assertEquals("COMPLETED", result.status());
        assertEquals(1, result.confirmedBreakingCount());
        assertTrue(result.findings().stream().anyMatch(f ->
                f.findingType() == ApiFindingType.METHOD_REMOVED
                        && f.affectedMember() != null && f.affectedMember().startsWith("consume(")
                        && f.evidence().contains("reason=PARAMETER_TYPE_MISMATCH")));
    }

    @Test
    void resolvesInheritedAndInterfaceMethods() throws Exception {
        Path repo = tempDir.resolve("m2-hier");
        compileJar(repo, "com.acc", "hier-lib", "1.0", Map.of(
                "com/acc/Runner.java", """
                        package com.acc;
                        public interface Runner {
                            void execute(String task);
                        }
                        """,
                "com/acc/Base.java", """
                        package com.acc;
                        public class Base {
                            public void start() {}
                        }
                        """,
                "com/acc/Worker.java", """
                        package com.acc;
                        public class Worker extends Base implements Runner {
                            @Override
                            public void execute(String task) {}
                        }
                        """
        ));
        compileJar(repo, "com.acc", "hier-lib", "2.0", Map.of(
                "com/acc/Runner.java", """
                        package com.acc;
                        public interface Runner {
                            void execute(String task);
                        }
                        """,
                "com/acc/Base.java", """
                        package com.acc;
                        public class Base {
                            public void start() {}
                        }
                        """,
                "com/acc/Worker.java", """
                        package com.acc;
                        public class Worker extends Base implements Runner {
                            @Override
                            public void execute(String task) {}
                        }
                        """
        ));

        SourceCodeAnalysisResult src = parseProject("""
                package com.app;
                import com.acc.Worker;
                public class UseHier {
                    public void run() {
                        Worker w = new Worker();
                        w.start();
                        w.execute("job");
                    }
                }
                """);

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyze(
                src, List.of(new ApiUsageAnalyzer.DependencyVersionChange("com.acc", "hier-lib", "1.0", "2.0")), repo
        );

        assertEquals("COMPLETED", result.status());
        assertEquals(0, result.confirmedBreakingCount());
        assertEquals(0, result.potentialBreakingCount());
        assertTrue(result.compatibleCount() >= 2);
    }

    @Test
    void detectsReturnTypeStaticModifierAndVisibilityRegressions() throws Exception {
        Path repo = tempDir.resolve("m2-mod");
        compileJar(repo, "com.acc", "mod-lib", "1.0", Map.of(
                "com/acc/Service.java", """
                        package com.acc;
                        public class Service {
                            public String fetch() { return "ok"; }
                            public static void ping() {}
                            public void open() {}
                        }
                        """
        ));
        compileJar(repo, "com.acc", "mod-lib", "2.0", Map.of(
                "com/acc/Service.java", """
                        package com.acc;
                        public class Service {
                            public int fetch() { return 1; }
                            public void ping() {}
                            protected void open() {}
                        }
                        """
        ));

        SourceCodeAnalysisResult src = parseProject("""
                package com.app;
                import com.acc.Service;
                public class UseMod {
                    public void run() {
                        Service s = new Service();
                        s.fetch();
                        Service.ping();
                        s.open();
                    }
                }
                """);

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyze(
                src, List.of(new ApiUsageAnalyzer.DependencyVersionChange("com.acc", "mod-lib", "1.0", "2.0")), repo
        );

        assertEquals("COMPLETED", result.status());
        assertEquals(3, result.confirmedBreakingCount());
        assertTrue(result.findings().stream().anyMatch(f ->
                f.affectedMember() != null && f.affectedMember().startsWith("fetch(")
                        && f.evidence().contains("reason=RETURN_TYPE_CHANGED")));
        assertTrue(result.findings().stream().anyMatch(f ->
                f.affectedMember() != null && f.affectedMember().startsWith("ping(")
                        && f.evidence().contains("reason=STATIC_MODIFIER_CHANGED")));
        assertTrue(result.findings().stream().anyMatch(f ->
                f.affectedMember() != null && f.affectedMember().startsWith("open(")
                        && f.evidence().contains("reason=VISIBILITY_REDUCED")));
    }

    @Test
    void reportsCompatibleWhenAddingOverloadWithoutRemovingUsedOne() throws Exception {
        Path repo = tempDir.resolve("m2-add-ov");
        compileJar(repo, "com.acc", "add-lib", "1.0", Map.of(
                "com/acc/Calc.java", """
                        package com.acc;
                        public class Calc {
                            public int add(int a, int b) { return a + b; }
                        }
                        """
        ));
        compileJar(repo, "com.acc", "add-lib", "2.0", Map.of(
                "com/acc/Calc.java", """
                        package com.acc;
                        public class Calc {
                            public int add(int a, int b) { return a + b; }
                            public double add(double a, double b) { return a + b; }
                        }
                        """
        ));

        SourceCodeAnalysisResult src = parseProject("""
                package com.app;
                import com.acc.Calc;
                public class UseCalc {
                    public int run() {
                        Calc c = new Calc();
                        return c.add(1, 2);
                    }
                }
                """);

        ApiCompatibilityAnalysisResult result = apiAnalyzer.analyze(
                src, List.of(new ApiUsageAnalyzer.DependencyVersionChange("com.acc", "add-lib", "1.0", "2.0")), repo
        );

        assertEquals("COMPLETED", result.status());
        assertEquals(0, result.confirmedBreakingCount());
        assertEquals(0, result.potentialBreakingCount());
    }

    private SourceCodeAnalysisResult parseProject(String javaSource) throws IOException {
        Path project = tempDir.resolve("proj-" + System.nanoTime());
        Path pkg = project.resolve("src/main/java/com/app");
        Files.createDirectories(pkg);
        Files.writeString(pkg.resolve("Sample.java"), javaSource);
        return sourceAnalyzer.analyzeProject(project);
    }

    private void compileJar(
            Path repoRoot,
            String groupId,
            String artifactId,
            String version,
            Map<String, String> sources
    ) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            return;
        }
        Path work = tempDir.resolve("build-" + artifactId + "-" + version + "-" + System.nanoTime());
        Path srcDir = work.resolve("src");
        Path classesDir = work.resolve("classes");
        Files.createDirectories(classesDir);

        List<String> args = new java.util.ArrayList<>();
        args.add("-d");
        args.add(classesDir.toString());
        for (Map.Entry<String, String> e : sources.entrySet()) {
            Path srcFile = srcDir.resolve(e.getKey());
            Files.createDirectories(srcFile.getParent());
            Files.writeString(srcFile, e.getValue());
            args.add(srcFile.toString());
        }

        int exit = compiler.run(null, null, null, args.toArray(new String[0]));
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
                } catch (IOException ex) {
                    throw new RuntimeException(ex);
                }
            });
        }
    }
}
