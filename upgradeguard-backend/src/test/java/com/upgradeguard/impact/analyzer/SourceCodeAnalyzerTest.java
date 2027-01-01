package com.upgradeguard.impact.analyzer;

import com.upgradeguard.impact.analyzer.dto.ParsedSourceFile;
import com.upgradeguard.impact.analyzer.dto.SourceCodeAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.SourceReferenceKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceCodeAnalyzerTest {

    private final SourceCodeAnalyzer analyzer = new SourceCodeAnalyzer();

    @TempDir
    Path tempDir;

    @Test
    void shouldParseImportsTypesMethodsConstructorsFieldsAndAnnotations() throws IOException {
        Path mainJava = tempDir.resolve("src/main/java/com/app");
        Files.createDirectories(mainJava);
        Files.writeString(mainJava.resolve("AppService.java"), """
                package com.app;

                import com.lib.Client;
                import com.lib.Config;

                @Deprecated
                public class AppService {
                    private final Client client = new Client("http://localhost");

                    public String execute() {
                        int timeout = Config.DEFAULT_TIMEOUT;
                        return client.send("ping", timeout);
                    }
                }
                """);

        SourceCodeAnalysisResult result = analyzer.analyzeProject(tempDir);

        assertEquals(1, result.totalFilesDiscovered());
        assertEquals(1, result.parsedFilesCount());
        assertEquals(0, result.failedFilesCount());
        assertEquals(1, result.files().size());

        ParsedSourceFile file = result.files().get(0);
        assertEquals("src/main/java/com/app/AppService.java", file.sourceFile());
        assertEquals("com.app", file.packageName());
        assertTrue(file.parsedSuccessfully());
        assertTrue(file.imports().contains("com.lib.Client"));
        assertTrue(file.imports().contains("com.lib.Config"));
        assertTrue(file.declaredTypes().contains("com.app.AppService"));

        assertTrue(file.references().stream().anyMatch(r ->
                r.kind() == SourceReferenceKind.CONSTRUCTOR_INVOCATION
                        && "com.lib.Client".equals(r.resolvedTypeName())
                        && Integer.valueOf(1).equals(r.argumentCount())
                        && r.resolved()));

        assertTrue(file.references().stream().anyMatch(r ->
                r.kind() == SourceReferenceKind.METHOD_INVOCATION
                        && "com.lib.Client".equals(r.resolvedTypeName())
                        && "send".equals(r.memberName())
                        && Integer.valueOf(2).equals(r.argumentCount())
                        && r.resolved()
                        && r.lineNumber() > 0));

        assertTrue(file.references().stream().anyMatch(r ->
                r.kind() == SourceReferenceKind.FIELD_ACCESS
                        && "com.lib.Config".equals(r.resolvedTypeName())
                        && "DEFAULT_TIMEOUT".equals(r.memberName())
                        && r.resolved()));

        assertTrue(file.references().stream().anyMatch(r ->
                r.kind() == SourceReferenceKind.ANNOTATION
                        && "Deprecated".equals(r.ownerTypeName())));
    }

    @Test
    void shouldHandleMultipleFilesAcrossMainAndTestSourceRoots() throws IOException {
        Path mainPkg = tempDir.resolve("src/main/java/com/example/core");
        Path testPkg = tempDir.resolve("src/test/java/com/example/core");
        Files.createDirectories(mainPkg);
        Files.createDirectories(testPkg);

        Files.writeString(mainPkg.resolve("Helper.java"), """
                package com.example.core;
                public class Helper {
                    public int compute() { return 42; }
                }
                """);
        Files.writeString(testPkg.resolve("HelperTest.java"), """
                package com.example.core;
                public class HelperTest {
                    public void verify() {
                        Helper h = new Helper();
                        h.compute();
                    }
                }
                """);

        SourceCodeAnalysisResult result = analyzer.analyzeProject(tempDir);

        assertEquals(2, result.totalFilesDiscovered());
        assertEquals(2, result.parsedFilesCount());
        assertEquals(0, result.failedFilesCount());
        assertEquals(2, result.sourceRoots().size());

        ParsedSourceFile testFile = result.files().stream()
                .filter(f -> f.sourceFile().endsWith("HelperTest.java"))
                .findFirst()
                .orElseThrow();

        // Same-package type resolution should resolve Helper.compute()
        assertTrue(testFile.references().stream().anyMatch(r ->
                r.kind() == SourceReferenceKind.METHOD_INVOCATION
                        && "com.example.core.Helper".equals(r.resolvedTypeName())
                        && "compute".equals(r.memberName())
                        && r.resolved()));
    }

    @Test
    void shouldHandleMalformedSourceFileGracefullyWithoutCrashing() throws IOException {
        Path mainPkg = tempDir.resolve("src/main/java/com/example");
        Files.createDirectories(mainPkg);

        Files.writeString(mainPkg.resolve("Valid.java"), """
                package com.example;
                public class Valid {}
                """);
        Files.writeString(mainPkg.resolve("Broken.java"), """
                package com.example;
                public class Broken {
                    public void nope( {{{
                """);

        SourceCodeAnalysisResult result = analyzer.analyzeProject(tempDir);

        assertEquals(2, result.totalFilesDiscovered());
        assertEquals(1, result.parsedFilesCount());
        assertEquals(1, result.failedFilesCount());
        assertFalse(result.diagnostics().isEmpty());
        assertTrue(result.files().stream().anyMatch(f -> f.sourceFile().endsWith("Broken.java") && !f.parsedSuccessfully()));
        assertTrue(result.files().stream().anyMatch(f -> f.sourceFile().endsWith("Valid.java") && f.parsedSuccessfully()));
    }

    @Test
    void shouldHandleEmptyAndMissingSourceDirectories() throws IOException {
        // Missing source dirs
        SourceCodeAnalysisResult missing = analyzer.analyzeProject(tempDir.resolve("does-not-exist"));
        assertEquals(0, missing.totalFilesDiscovered());
        assertFalse(missing.diagnostics().isEmpty());

        // Empty source dir
        Files.createDirectories(tempDir.resolve("src/main/java"));
        SourceCodeAnalysisResult empty = analyzer.analyzeProject(tempDir);
        assertEquals(0, empty.totalFilesDiscovered());
        assertEquals(0, empty.parsedFilesCount());
        assertEquals(0, empty.failedFilesCount());
    }

    @Test
    void shouldExtractQualifiedTypeReferencesWithoutImport() throws IOException {
        Path mainPkg = tempDir.resolve("src/main/java/com/app");
        Files.createDirectories(mainPkg);
        Files.writeString(mainPkg.resolve("QualifiedUser.java"), """
                package com.app;
                public class QualifiedUser {
                    private com.vendor.sdk.ApiClient client;
                }
                """);

        SourceCodeAnalysisResult result = analyzer.analyzeProject(tempDir);
        ParsedSourceFile file = result.files().get(0);

        assertTrue(file.references().stream().anyMatch(r ->
                r.kind() == SourceReferenceKind.QUALIFIED_TYPE_REFERENCE
                        && "com.vendor.sdk.ApiClient".equals(r.resolvedTypeName())
                        && "com.vendor.sdk".equals(r.packageName())
                        && r.resolved()));
    }
}
