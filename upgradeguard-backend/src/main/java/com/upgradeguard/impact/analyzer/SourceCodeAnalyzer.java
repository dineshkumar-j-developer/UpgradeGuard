package com.upgradeguard.impact.analyzer;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Position;
import com.github.javaparser.Problem;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayCreationExpr;
import com.github.javaparser.ast.expr.BooleanLiteralExpr;
import com.github.javaparser.ast.expr.CastExpr;
import com.github.javaparser.ast.expr.CharLiteralExpr;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.DoubleLiteralExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.IntegerLiteralExpr;
import com.github.javaparser.ast.expr.LongLiteralExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.NullLiteralExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.impact.analyzer.dto.ParsedSourceFile;
import com.upgradeguard.impact.analyzer.dto.SourceCodeAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.SourceReference;
import com.upgradeguard.impact.analyzer.dto.SourceReferenceKind;
import org.springframework.stereotype.Component;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Discovers and parses Java source files in a Maven project using JavaParser ASTs.
 * Extracts imports, type usages, qualified class references, method invocations,
 * constructor invocations, field accesses, and annotations with file paths and line numbers.
 *
 * <p>Performs intra-file lexical type resolution (explicit imports, static imports,
 * same-package declarations, and local/field variable declarations). References that
 * cannot be resolved confidently are explicitly preserved with {@code resolved = false}.
 */
@Component
public class SourceCodeAnalyzer {

    private static final List<String> DEFAULT_SOURCE_ROOTS = List.of(
            "src/main/java",
            "src/test/java"
    );

    private final ParserConfiguration parserConfiguration;

    public SourceCodeAnalyzer() {
        this.parserConfiguration = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
    }

    public SourceCodeAnalysisResult analyzeProject(Path projectRoot) {
        return analyzeProject(projectRoot, List.of());
    }

    public SourceCodeAnalysisResult analyzeProject(Path projectRoot, List<String> additionalSourceRoots) {
        List<DiagnosticResponse> diagnostics = new ArrayList<>();
        if (projectRoot == null) {
            diagnostics.add(new DiagnosticResponse("", "WARNING", "Project root is null; source analysis skipped."));
            return new SourceCodeAnalysisResult(null, List.of(), 0, 0, 0, List.of(), diagnostics);
        }

        Path normalizedRoot = projectRoot.toAbsolutePath().normalize();
        if (!Files.exists(normalizedRoot) || !Files.isDirectory(normalizedRoot)) {
            diagnostics.add(new DiagnosticResponse(
                    normalizedRoot.toString(),
                    "WARNING",
                    "Project root does not exist or is not a directory."
            ));
            return new SourceCodeAnalysisResult(normalizedRoot.toString(), List.of(), 0, 0, 0, List.of(), diagnostics);
        }

        List<Path> discoveredRoots = discoverSourceRoots(normalizedRoot, additionalSourceRoots, diagnostics);
        if (discoveredRoots.isEmpty()) {
            diagnostics.add(new DiagnosticResponse(
                    normalizedRoot.toString(),
                    "INFO",
                    "No Java source directories found under project root."
            ));
            return new SourceCodeAnalysisResult(
                    normalizedRoot.toString(),
                    List.of(),
                    0, 0, 0,
                    List.of(),
                    diagnostics
            );
        }

        List<Path> javaFiles = new ArrayList<>();
        for (Path root : discoveredRoots) {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(".java"))
                        .forEach(javaFiles::add);
            } catch (IOException e) {
                diagnostics.add(new DiagnosticResponse(
                        relativePath(normalizedRoot, root),
                        "WARNING",
                        "Failed to traverse source directory: " + e.getMessage()
                ));
            }
        }
        javaFiles.sort(Comparator.comparing(p -> relativePath(normalizedRoot, p)));

        // Collect all project-declared FQCNs first so same-package references can be resolved accurately.
        JavaParser parser = new JavaParser(parserConfiguration);
        Map<Path, ParseResult<CompilationUnit>> parsedUnits = new LinkedHashMap<>();
        Set<String> projectDeclaredTypes = new LinkedHashSet<>();

        for (Path file : javaFiles) {
            String rel = relativePath(normalizedRoot, file);
            try {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                ParseResult<CompilationUnit> result = parser.parse(content);
                parsedUnits.put(file, result);
                result.getResult().ifPresent(cu -> {
                    String pkg = cu.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
                    collectDeclaredTypeNames(cu, pkg, projectDeclaredTypes);
                });
            } catch (IOException e) {
                diagnostics.add(new DiagnosticResponse(rel, "ERROR", "Failed to read source file: " + e.getMessage()));
                parsedUnits.put(file, null);
            }
        }

        List<ParsedSourceFile> parsedFiles = new ArrayList<>();
        int successCount = 0;
        int failedCount = 0;

        for (Path file : javaFiles) {
            String rel = relativePath(normalizedRoot, file);
            ParseResult<CompilationUnit> parseResult = parsedUnits.get(file);
            if (parseResult == null) {
                failedCount++;
                parsedFiles.add(new ParsedSourceFile(
                        rel, "", List.of(), List.of(), List.of(), List.of(), List.of(),
                        List.of("I/O error reading source file")
                ));
                continue;
            }

            List<String> parseErrors = new ArrayList<>();
            if (!parseResult.isSuccessful()) {
                for (Problem problem : parseResult.getProblems()) {
                    parseErrors.add(problem.getMessage());
                }
                diagnostics.add(new DiagnosticResponse(
                        rel,
                        "WARNING",
                        "Java parse error(s) in " + rel + ": " + parseErrors.size() + " problem(s)."
                ));
            }

            Optional<CompilationUnit> unitOpt = parseResult.getResult();
            if (unitOpt.isEmpty()) {
                failedCount++;
                parsedFiles.add(new ParsedSourceFile(
                        rel, "", List.of(), List.of(), List.of(), List.of(), List.of(),
                        parseErrors.isEmpty() ? List.of("Empty compilation unit") : parseErrors
                ));
                continue;
            }

            ParsedSourceFile parsed = extractFromCompilationUnit(rel, unitOpt.get(), projectDeclaredTypes, parseErrors);
            parsedFiles.add(parsed);
            if (parseErrors.isEmpty()) {
                successCount++;
            } else {
                failedCount++;
            }
        }

        List<String> relativeRoots = discoveredRoots.stream()
                .map(r -> relativePath(normalizedRoot, r))
                .distinct()
                .sorted()
                .toList();

        return new SourceCodeAnalysisResult(
                normalizedRoot.toString(),
                relativeRoots,
                javaFiles.size(),
                successCount,
                failedCount,
                parsedFiles,
                diagnostics
        );
    }

    private List<Path> discoverSourceRoots(
            Path projectRoot,
            List<String> additionalSourceRoots,
            List<DiagnosticResponse> diagnostics
    ) {
        Set<Path> candidates = new LinkedHashSet<>();

        for (String def : DEFAULT_SOURCE_ROOTS) {
            candidates.add(projectRoot.resolve(def).normalize());
        }

        if (additionalSourceRoots != null) {
            for (String extra : additionalSourceRoots) {
                if (extra != null && !extra.isBlank()) {
                    Path resolved = resolveSafeRelative(projectRoot, extra.trim(), diagnostics);
                    if (resolved != null) {
                        candidates.add(resolved);
                    }
                }
            }
        }

        // Check root pom.xml and immediate module pom.xml files for custom <sourceDirectory>/<testSourceDirectory>.
        try (Stream<Path> walk = Files.walk(projectRoot, 4)) {
            List<Path> poms = walk.filter(Files::isRegularFile)
                    .filter(p -> "pom.xml".equals(p.getFileName().toString()))
                    .filter(p -> !p.toString().replace('\\', '/').contains("/target/"))
                    .sorted()
                    .toList();
            for (Path pom : poms) {
                Path moduleDir = pom.getParent();
                if (moduleDir == null) {
                    continue;
                }
                for (String def : DEFAULT_SOURCE_ROOTS) {
                    candidates.add(moduleDir.resolve(def).normalize());
                }
                extractPomSourceDirs(pom, moduleDir, projectRoot, candidates, diagnostics);
            }
        } catch (IOException e) {
            diagnostics.add(new DiagnosticResponse(
                    projectRoot.toString(),
                    "WARNING",
                    "Failed to scan for Maven modules: " + e.getMessage()
            ));
        }

        return candidates.stream()
                .filter(p -> p.startsWith(projectRoot))
                .filter(Files::isDirectory)
                .sorted()
                .toList();
    }

    private void extractPomSourceDirs(
            Path pomPath,
            Path moduleDir,
            Path projectRoot,
            Set<Path> candidates,
            List<DiagnosticResponse> diagnostics
    ) {
        try (InputStream in = Files.newInputStream(pomPath)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            Document doc = factory.newDocumentBuilder().parse(in);
            addTagPaths(doc, "sourceDirectory", moduleDir, projectRoot, candidates, diagnostics);
            addTagPaths(doc, "testSourceDirectory", moduleDir, projectRoot, candidates, diagnostics);
        } catch (Exception e) {
            diagnostics.add(new DiagnosticResponse(
                    relativePath(projectRoot, pomPath),
                    "WARNING",
                    "Could not inspect POM for custom source directories: " + e.getMessage()
            ));
        }
    }

    private void addTagPaths(
            Document doc,
            String tagName,
            Path moduleDir,
            Path projectRoot,
            Set<Path> candidates,
            List<DiagnosticResponse> diagnostics
    ) {
        NodeList nodes = doc.getElementsByTagName(tagName);
        for (int i = 0; i < nodes.getLength(); i++) {
            org.w3c.dom.Node n = nodes.item(i);
            if (n instanceof Element el && el.getParentNode() != null
                    && "build".equals(el.getParentNode().getNodeName())) {
                String text = el.getTextContent();
                if (text != null && !text.isBlank() && !text.contains("${")) {
                    Path resolved = resolveSafeRelative(moduleDir, text.trim(), diagnostics);
                    if (resolved != null && resolved.startsWith(projectRoot)) {
                        candidates.add(resolved);
                    }
                }
            }
        }
    }

    private Path resolveSafeRelative(Path base, String raw, List<DiagnosticResponse> diagnostics) {
        try {
            Path p = Path.of(raw);
            if (p.isAbsolute()) {
                return null;
            }
            Path normalized = base.resolve(p).normalize();
            if (!normalized.startsWith(base.toAbsolutePath().normalize())) {
                return null;
            }
            return normalized;
        } catch (Exception e) {
            diagnostics.add(new DiagnosticResponse(raw, "WARNING", "Invalid source root path: " + raw));
            return null;
        }
    }

    private ParsedSourceFile extractFromCompilationUnit(
            String relFile,
            CompilationUnit cu,
            Set<String> projectDeclaredTypes,
            List<String> parseErrors
    ) {
        String packageName = cu.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");

        List<String> declaredTypes = new ArrayList<>();
        Set<String> declaredTypeSet = new LinkedHashSet<>();
        collectDeclaredTypeNames(cu, packageName, declaredTypeSet);
        declaredTypes.addAll(declaredTypeSet);

        List<String> explicitImports = new ArrayList<>();
        List<String> wildcardImports = new ArrayList<>();
        List<String> staticImports = new ArrayList<>();
        Map<String, String> simpleToFqcn = new LinkedHashMap<>();
        Map<String, String> staticMemberToOwner = new LinkedHashMap<>();
        List<SourceReference> references = new ArrayList<>();

        for (ImportDeclaration imp : cu.getImports()) {
            String name = imp.getNameAsString();
            int line = lineOf(imp);
            int col = colOf(imp);
            if (imp.isStatic()) {
                staticImports.add(imp.isAsterisk() ? name + ".*" : name);
                if (!imp.isAsterisk()) {
                    int lastDot = name.lastIndexOf('.');
                    if (lastDot > 0) {
                        String owner = name.substring(0, lastDot);
                        String member = name.substring(lastDot + 1);
                        staticMemberToOwner.put(member, owner);
                        references.add(new SourceReference(
                                SourceReferenceKind.IMPORT, relFile, line, col,
                                packageOf(owner), owner, member, null,
                                imp.toString().trim(), owner, true
                        ));
                    }
                } else {
                    references.add(new SourceReference(
                            SourceReferenceKind.IMPORT, relFile, line, col,
                            packageOf(name), name, "*", null,
                            imp.toString().trim(), name, true
                    ));
                }
            } else if (imp.isAsterisk()) {
                wildcardImports.add(name);
                references.add(new SourceReference(
                        SourceReferenceKind.IMPORT, relFile, line, col,
                        name, null, "*", null,
                        imp.toString().trim(), null, false
                ));
            } else {
                explicitImports.add(name);
                String simple = simpleNameOf(name);
                simpleToFqcn.put(simple, name);
                references.add(new SourceReference(
                        SourceReferenceKind.IMPORT, relFile, line, col,
                        packageOf(name), name, null, null,
                        imp.toString().trim(), name, true
                ));
            }
        }

        // Map simple names of declared types in the same package.
        for (String fqcn : projectDeclaredTypes) {
            if (packageName.equals(packageOf(fqcn))) {
                simpleToFqcn.putIfAbsent(simpleNameOf(fqcn), fqcn);
            }
        }

        // Build variable/field/parameter type table (preserving array dimensions) for intra-file receiver & argument resolution.
        Map<String, String> variableTypes = new LinkedHashMap<>();
        cu.findAll(FieldDeclaration.class).forEach(fd -> {
            for (VariableDeclarator vd : fd.getVariables()) {
                String resolvedType = resolveTypeNameWithArrays(vd.getType().asString(), simpleToFqcn);
                if (resolvedType != null) {
                    variableTypes.putIfAbsent(vd.getNameAsString(), resolvedType);
                }
            }
        });
        cu.findAll(Parameter.class).forEach(p -> {
            String rawType = p.getType().asString() + (p.isVarArgs() ? "[]" : "");
            String resolvedType = resolveTypeNameWithArrays(rawType, simpleToFqcn);
            if (resolvedType != null) {
                variableTypes.putIfAbsent(p.getNameAsString(), resolvedType);
            }
        });
        cu.findAll(VariableDeclarationExpr.class).forEach(vde -> {
            for (VariableDeclarator vd : vde.getVariables()) {
                String resolvedType = resolveTypeNameWithArrays(vd.getType().asString(), simpleToFqcn);
                if (resolvedType != null) {
                    variableTypes.putIfAbsent(vd.getNameAsString(), resolvedType);
                }
            }
        });

        // Extract type references (both simple & fully qualified).
        for (ClassOrInterfaceType type : cu.findAll(ClassOrInterfaceType.class)) {
            String raw = type.getNameWithScope();
            boolean isQualified = type.getScope().isPresent() && raw.contains(".");
            String resolved = resolveTypeName(raw, packageName, simpleToFqcn);
            String owner = resolved != null ? resolved : raw;
            references.add(new SourceReference(
                    isQualified ? SourceReferenceKind.QUALIFIED_TYPE_REFERENCE : SourceReferenceKind.TYPE_REFERENCE,
                    relFile, lineOf(type), colOf(type),
                    resolved != null ? packageOf(resolved) : (isQualified ? packageOf(raw) : ""),
                    owner, null, null,
                    raw, resolved, resolved != null
            ));
        }

        // Extract annotations.
        for (AnnotationExpr ann : cu.findAll(AnnotationExpr.class)) {
            String raw = ann.getNameAsString();
            String resolved = resolveTypeName(raw, packageName, simpleToFqcn);
            references.add(new SourceReference(
                    SourceReferenceKind.ANNOTATION,
                    relFile, lineOf(ann), colOf(ann),
                    resolved != null ? packageOf(resolved) : (raw.contains(".") ? packageOf(raw) : ""),
                    resolved != null ? resolved : raw, null, null,
                    "@" + raw, resolved, resolved != null
            ));
        }

        // Extract constructor invocations with inferred argument types.
        for (ObjectCreationExpr oce : cu.findAll(ObjectCreationExpr.class)) {
            String raw = oce.getType().getNameWithScope();
            String resolved = resolveTypeName(raw, packageName, simpleToFqcn);
            List<String> argTypes = inferArgumentTypes(oce.getArguments(), variableTypes, simpleToFqcn);
            references.add(new SourceReference(
                    SourceReferenceKind.CONSTRUCTOR_INVOCATION,
                    relFile, lineOf(oce), colOf(oce),
                    resolved != null ? packageOf(resolved) : (raw.contains(".") ? packageOf(raw) : ""),
                    resolved != null ? resolved : raw,
                    "<init>",
                    oce.getArguments().size(),
                    oce.toString().trim(),
                    resolved,
                    resolved != null,
                    argTypes,
                    false
            ));
        }

        // Extract method invocations with inferred argument types and static/instance target tracking.
        for (MethodCallExpr mce : cu.findAll(MethodCallExpr.class)) {
            String methodName = mce.getNameAsString();
            int argCount = mce.getArguments().size();
            List<String> argTypes = inferArgumentTypes(mce.getArguments(), variableTypes, simpleToFqcn);
            String owner = null;
            boolean resolved = false;
            boolean staticTarget = false;

            if (mce.getScope().isPresent()) {
                Expression scope = mce.getScope().get();
                if (scope instanceof NameExpr ne) {
                    String scopeName = ne.getNameAsString();
                    if (variableTypes.containsKey(scopeName)) {
                        owner = stripArrays(variableTypes.get(scopeName));
                        resolved = true;
                        staticTarget = false;
                    } else if (simpleToFqcn.containsKey(scopeName)) {
                        owner = simpleToFqcn.get(scopeName);
                        resolved = true;
                        staticTarget = true;
                    } else {
                        owner = scopeName;
                    }
                } else if (scope instanceof FieldAccessExpr fae) {
                    String rawScope = fae.toString();
                    String resolvedScope = resolveTypeName(rawScope, packageName, simpleToFqcn);
                    if (resolvedScope != null) {
                        owner = resolvedScope;
                        resolved = true;
                        staticTarget = true;
                    } else {
                        owner = rawScope;
                    }
                } else if (scope instanceof ObjectCreationExpr oce) {
                    String resolvedType = resolveTypeName(oce.getType().getNameWithScope(), packageName, simpleToFqcn);
                    if (resolvedType != null) {
                        owner = resolvedType;
                        resolved = true;
                        staticTarget = false;
                    } else {
                        owner = oce.getType().getNameWithScope();
                    }
                } else {
                    owner = scope.toString();
                }
            } else if (staticMemberToOwner.containsKey(methodName)) {
                owner = staticMemberToOwner.get(methodName);
                resolved = true;
                staticTarget = true;
            }

            references.add(new SourceReference(
                    SourceReferenceKind.METHOD_INVOCATION,
                    relFile, lineOf(mce), colOf(mce),
                    resolved && owner != null ? packageOf(owner) : "",
                    owner,
                    methodName,
                    argCount,
                    truncate(mce.toString().trim(), 200),
                    resolved ? owner : null,
                    resolved,
                    argTypes,
                    staticTarget
            ));
        }

        // Extract field accesses (excluding package-name prefixes that are just scopes of other FieldAccessExpr/MethodCallExpr).
        for (FieldAccessExpr fae : cu.findAll(FieldAccessExpr.class)) {
            String fieldName = fae.getNameAsString();
            String scopeStr = fae.getScope().toString();
            // Skip intermediate parts of fully qualified type names like com.example.Foo
            if (isLikelyPackageOrTypePrefix(fae)) {
                continue;
            }
            String owner = null;
            boolean resolved = false;
            if (variableTypes.containsKey(scopeStr)) {
                owner = variableTypes.get(scopeStr);
                resolved = true;
            } else {
                String resolvedScope = resolveTypeName(scopeStr, packageName, simpleToFqcn);
                if (resolvedScope != null) {
                    owner = resolvedScope;
                    resolved = true;
                } else {
                    owner = scopeStr;
                }
            }

            references.add(new SourceReference(
                    SourceReferenceKind.FIELD_ACCESS,
                    relFile, lineOf(fae), colOf(fae),
                    resolved && owner != null ? packageOf(owner) : "",
                    owner,
                    fieldName,
                    null,
                    truncate(fae.toString().trim(), 200),
                    resolved ? owner : null,
                    resolved
            ));
        }

        return new ParsedSourceFile(
                relFile,
                packageName,
                declaredTypes,
                explicitImports,
                wildcardImports,
                staticImports,
                references,
                parseErrors
        );
    }

    private boolean isLikelyPackageOrTypePrefix(FieldAccessExpr fae) {
        Node parent = fae.getParentNode().orElse(null);
        if (parent instanceof MethodCallExpr mce && mce.getScope().isPresent() && mce.getScope().get() == fae) {
            return true;
        }
        String scope = fae.getScope().toString();
        return Character.isLowerCase(fae.getNameAsString().charAt(0)) && scope.contains(".")
                && !Character.isUpperCase(simpleNameOf(scope).charAt(0));
    }

    private void collectDeclaredTypeNames(CompilationUnit cu, String packageName, Set<String> out) {
        for (ClassOrInterfaceDeclaration c : cu.findAll(ClassOrInterfaceDeclaration.class)) {
            c.getFullyQualifiedName().ifPresentOrElse(out::add,
                    () -> out.add(prefixPackage(packageName, c.getNameAsString())));
        }
        for (EnumDeclaration e : cu.findAll(EnumDeclaration.class)) {
            e.getFullyQualifiedName().ifPresentOrElse(out::add,
                    () -> out.add(prefixPackage(packageName, e.getNameAsString())));
        }
        for (RecordDeclaration r : cu.findAll(RecordDeclaration.class)) {
            r.getFullyQualifiedName().ifPresentOrElse(out::add,
                    () -> out.add(prefixPackage(packageName, r.getNameAsString())));
        }
        for (AnnotationDeclaration a : cu.findAll(AnnotationDeclaration.class)) {
            a.getFullyQualifiedName().ifPresentOrElse(out::add,
                    () -> out.add(prefixPackage(packageName, a.getNameAsString())));
        }
    }

    private static final Set<String> JAVA_LANG_TYPES = Set.of(
            "Object", "String", "CharSequence", "Comparable", "Iterable", "Class", "Void",
            "Boolean", "Byte", "Short", "Character", "Integer", "Long", "Float", "Double",
            "Number", "Throwable", "Exception", "RuntimeException", "Error", "Enum", "StringBuilder"
    );

    private static final Set<String> PRIMITIVE_TYPES = Set.of(
            "boolean", "byte", "short", "char", "int", "long", "float", "double", "void"
    );

    private List<String> inferArgumentTypes(
            List<Expression> arguments,
            Map<String, String> variableTypes,
            Map<String, String> simpleToFqcn
    ) {
        if (arguments == null || arguments.isEmpty()) {
            return List.of();
        }
        List<String> inferred = new ArrayList<>(arguments.size());
        for (Expression expr : arguments) {
            inferred.add(inferExpressionType(expr, variableTypes, simpleToFqcn));
        }
        return inferred;
    }

    private String inferExpressionType(
            Expression expr,
            Map<String, String> variableTypes,
            Map<String, String> simpleToFqcn
    ) {
        if (expr == null) {
            return "?";
        }
        if (expr instanceof StringLiteralExpr) {
            return "java.lang.String";
        }
        if (expr instanceof CharLiteralExpr) {
            return "char";
        }
        if (expr instanceof BooleanLiteralExpr) {
            return "boolean";
        }
        if (expr instanceof IntegerLiteralExpr) {
            return "int";
        }
        if (expr instanceof LongLiteralExpr) {
            return "long";
        }
        if (expr instanceof DoubleLiteralExpr dle) {
            String v = dle.getValue();
            return (v.endsWith("f") || v.endsWith("F")) ? "float" : "double";
        }
        if (expr instanceof NullLiteralExpr) {
            return "null";
        }
        if (expr instanceof ClassExpr) {
            return "java.lang.Class";
        }
        if (expr instanceof NameExpr ne) {
            return variableTypes.getOrDefault(ne.getNameAsString(), "?");
        }
        if (expr instanceof ObjectCreationExpr oce) {
            String resolved = resolveTypeNameWithArrays(oce.getType().getNameWithScope(), simpleToFqcn);
            return resolved != null ? resolved : "?";
        }
        if (expr instanceof ArrayCreationExpr ace) {
            String elem = resolveTypeNameWithArrays(ace.getElementType().asString(), simpleToFqcn);
            if (elem == null) {
                return "?";
            }
            int dims = Math.max(1, ace.getLevels().size());
            return elem + "[]".repeat(dims);
        }
        if (expr instanceof CastExpr ce) {
            String resolved = resolveTypeNameWithArrays(ce.getType().asString(), simpleToFqcn);
            return resolved != null ? resolved : "?";
        }
        return "?";
    }

    private String resolveTypeNameWithArrays(String rawType, Map<String, String> simpleToFqcn) {
        if (rawType == null || rawType.isBlank()) {
            return null;
        }
        String cleaned = rawType.trim();
        int dims = 0;
        while (cleaned.endsWith("[]")) {
            dims++;
            cleaned = cleaned.substring(0, cleaned.length() - 2).trim();
        }
        int genericIdx = cleaned.indexOf('<');
        if (genericIdx >= 0) {
            cleaned = cleaned.substring(0, genericIdx).trim();
        }
        if (cleaned.isEmpty()) {
            return null;
        }
        String base;
        if (PRIMITIVE_TYPES.contains(cleaned) || cleaned.contains(".")) {
            base = cleaned;
        } else if (simpleToFqcn.containsKey(cleaned)) {
            base = simpleToFqcn.get(cleaned);
        } else if (JAVA_LANG_TYPES.contains(cleaned)) {
            base = "java.lang." + cleaned;
        } else {
            return null;
        }
        return base + "[]".repeat(dims);
    }

    private static String stripArrays(String type) {
        if (type == null) {
            return null;
        }
        String cleaned = type;
        while (cleaned.endsWith("[]")) {
            cleaned = cleaned.substring(0, cleaned.length() - 2);
        }
        return cleaned;
    }

    private String resolveTypeName(String rawType, String packageName, Map<String, String> simpleToFqcn) {
        if (rawType == null || rawType.isBlank()) {
            return null;
        }
        String cleaned = rawType;
        int genericIdx = cleaned.indexOf('<');
        if (genericIdx >= 0) {
            cleaned = cleaned.substring(0, genericIdx);
        }
        cleaned = cleaned.replace("[]", "").trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        if (cleaned.contains(".")) {
            return cleaned;
        }
        return simpleToFqcn.get(cleaned);
    }

    private static String prefixPackage(String pkg, String simple) {
        return (pkg == null || pkg.isBlank()) ? simple : pkg + "." + simple;
    }

    private static String packageOf(String fqcn) {
        if (fqcn == null) {
            return "";
        }
        int lastDot = fqcn.lastIndexOf('.');
        return lastDot > 0 ? fqcn.substring(0, lastDot) : "";
    }

    private static String simpleNameOf(String fqcn) {
        if (fqcn == null) {
            return "";
        }
        int lastDot = fqcn.lastIndexOf('.');
        return lastDot >= 0 ? fqcn.substring(lastDot + 1) : fqcn;
    }

    private static int lineOf(Node node) {
        return node.getBegin().map(p -> p.line).orElse(0);
    }

    private static int colOf(Node node) {
        return node.getBegin().map(p -> p.column).orElse(0);
    }

    private static String relativePath(Path root, Path target) {
        try {
            return root.relativize(target).toString().replace('\\', '/');
        } catch (IllegalArgumentException e) {
            return target.toString().replace('\\', '/');
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen) + "...";
    }

    /**
     * Helper to extract method names declared in a compilation unit (used by diagnostics/testing if needed).
     */
    @SuppressWarnings("unused")
    private List<String> declaredMethods(CompilationUnit cu) {
        return cu.findAll(MethodDeclaration.class).stream()
                .map(MethodDeclaration::getNameAsString)
                .toList();
    }
}
