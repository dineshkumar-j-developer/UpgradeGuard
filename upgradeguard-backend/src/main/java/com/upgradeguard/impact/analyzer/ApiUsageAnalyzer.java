package com.upgradeguard.impact.analyzer;

import com.upgradeguard.dependency.dto.DiagnosticResponse;
import com.upgradeguard.dependency.graph.ArtifactCoordinate;
import com.upgradeguard.dependency.graph.ArtifactResolutionFailureCategory;
import com.upgradeguard.dependency.graph.ArtifactResolutionResult;
import com.upgradeguard.dependency.graph.MavenDependencyGraphResolver;
import com.upgradeguard.dependency.graph.MavenResolverConfiguration;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.ApiCompatibilityFinding;
import com.upgradeguard.impact.analyzer.dto.ApiFindingType;
import com.upgradeguard.impact.analyzer.dto.ArtifactApiMetadata;
import com.upgradeguard.impact.analyzer.dto.ClassApiMetadata;
import com.upgradeguard.impact.analyzer.dto.CompatibilityStatus;
import com.upgradeguard.impact.analyzer.dto.FieldApiMetadata;
import com.upgradeguard.impact.analyzer.dto.MethodApiMetadata;
import com.upgradeguard.impact.analyzer.dto.ParsedSourceFile;
import com.upgradeguard.impact.analyzer.dto.SourceCodeAnalysisResult;
import com.upgradeguard.impact.analyzer.dto.SourceReference;
import com.upgradeguard.impact.analyzer.dto.SourceReferenceKind;
import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.GraphComparisonResponse;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.impact.risk.dto.ConfidenceLevel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Connects parsed Java source-code references with bytecode API metadata from
 * original and upgraded Maven dependency JARs to identify structural API compatibility issues.
 *
 * <p>Does not generate false warnings for imports/references owned by unrelated dependencies.
 * Missing or incomplete metadata is reported honestly as {@link CompatibilityStatus#INSUFFICIENT_EVIDENCE}
 * or {@link CompatibilityStatus#POTENTIAL_BREAKING_CHANGE}, never silently treated as compatible.
 */
@Component
public class ApiUsageAnalyzer {

    private final JarApiMetadataExtractor metadataExtractor;
    private final MavenDependencyGraphResolver artifactResolver;

    public ApiUsageAnalyzer(JarApiMetadataExtractor metadataExtractor) {
        this(metadataExtractor, null);
    }

    @Autowired
    public ApiUsageAnalyzer(
            JarApiMetadataExtractor metadataExtractor,
            MavenDependencyGraphResolver artifactResolver
    ) {
        this.metadataExtractor = metadataExtractor;
        this.artifactResolver = artifactResolver;
    }

    public List<DependencyVersionChange> extractVersionChanges(GraphComparisonResponse comparison) {
        if (comparison == null) {
            return List.of();
        }
        Map<String, DependencyVersionChange> unique = new LinkedHashMap<>();
        for (ContextComparisonResponse ctx : comparison.contexts()) {
            for (ModuleComparisonResponse mod : ctx.moduleComparisons()) {
                for (DependencyChangeResponse change : mod.changes()) {
                    if (change.changeType() != DependencyChangeType.VERSION_CHANGED) {
                        continue;
                    }
                    if (change.beforeVersion() == null || change.afterVersion() == null
                            || change.beforeVersion().equals(change.afterVersion())) {
                        continue;
                    }
                    String[] parts = change.versionlessKey() == null ? new String[0] : change.versionlessKey().split(":");
                    if (parts.length < 2) {
                        continue;
                    }
                    String groupId = parts[0];
                    String artifactId = parts[1];
                    String key = groupId + ":" + artifactId + ":" + change.beforeVersion() + "->" + change.afterVersion();
                    unique.putIfAbsent(key, new DependencyVersionChange(
                            groupId, artifactId, change.beforeVersion(), change.afterVersion()
                    ));
                }
            }
        }
        List<DependencyVersionChange> sorted = new ArrayList<>(unique.values());
        sorted.sort(Comparator.comparing(DependencyVersionChange::groupId)
                .thenComparing(DependencyVersionChange::artifactId)
                .thenComparing(DependencyVersionChange::originalVersion)
                .thenComparing(DependencyVersionChange::upgradedVersion));
        return sorted;
    }

    public ApiCompatibilityAnalysisResult analyze(
            SourceCodeAnalysisResult sourceResult,
            GraphComparisonResponse comparison,
            Path localRepositoryPath
    ) {
        List<DependencyVersionChange> changes = extractVersionChanges(comparison);
        return analyze(sourceResult, changes, localRepositoryPath);
    }

    public ApiCompatibilityAnalysisResult analyze(
            SourceCodeAnalysisResult sourceResult,
            GraphComparisonResponse comparison,
            MavenResolverConfiguration resolverConfiguration
    ) {
        List<DependencyVersionChange> changes = extractVersionChanges(comparison);
        return analyze(sourceResult, changes, resolverConfiguration);
    }

    public ApiCompatibilityAnalysisResult analyze(
            SourceCodeAnalysisResult sourceResult,
            List<DependencyVersionChange> versionChanges,
            Path localRepositoryPath
    ) {
        MavenResolverConfiguration offlineConfig = localRepositoryPath == null
                ? null
                : MavenResolverConfiguration.offline(localRepositoryPath);
        return analyze(sourceResult, versionChanges, offlineConfig);
    }

    public ApiCompatibilityAnalysisResult analyze(
            SourceCodeAnalysisResult sourceResult,
            List<DependencyVersionChange> versionChanges,
            MavenResolverConfiguration resolverConfiguration
    ) {
        List<DiagnosticResponse> diagnostics = new ArrayList<>();
        if (versionChanges == null || versionChanges.isEmpty()) {
            return ApiCompatibilityAnalysisResult.empty("NO_VERSION_CHANGES", diagnostics);
        }

        List<DependencyApiPair> pairs = new ArrayList<>();
        for (DependencyVersionChange change : versionChanges) {
            ArtifactApiMetadata orig = resolveAndExtract(
                    "original", change.groupId(), change.artifactId(), change.originalVersion(),
                    resolverConfiguration, diagnostics
            );
            ArtifactApiMetadata upg = resolveAndExtract(
                    "upgraded", change.groupId(), change.artifactId(), change.upgradedVersion(),
                    resolverConfiguration, diagnostics
            );
            pairs.add(new DependencyApiPair(
                    change.groupId(),
                    change.artifactId(),
                    change.originalVersion(),
                    change.upgradedVersion(),
                    orig,
                    upg
            ));
        }

        ApiCompatibilityAnalysisResult result = analyzeWithMetadata(sourceResult, pairs);
        if (diagnostics.isEmpty()) {
            return result;
        }
        List<DiagnosticResponse> merged = new ArrayList<>(diagnostics);
        merged.addAll(result.diagnostics());
        return new ApiCompatibilityAnalysisResult(
                result.status(),
                result.analyzedDependencies(),
                result.sourceFilesAnalyzed(),
                result.findings(),
                result.confirmedBreakingCount(),
                result.potentialBreakingCount(),
                result.compatibleCount(),
                result.unresolvedCount(),
                result.insufficientEvidenceCount(),
                merged
        );
    }

    private ArtifactApiMetadata resolveAndExtract(
            String role,
            String groupId,
            String artifactId,
            String version,
            MavenResolverConfiguration resolverConfiguration,
            List<DiagnosticResponse> diagnostics
    ) {
        if (resolverConfiguration == null || resolverConfiguration.localRepositoryPath() == null) {
            String msg = "role=" + role + ", status=FAILED, failureCategory="
                    + ArtifactResolutionFailureCategory.INVALID_ARTIFACT
                    + ", message=Local Maven repository path is not configured.";
            diagnostics.add(new DiagnosticResponse(groupId + ":" + artifactId + ":" + version, "WARNING", msg));
            return ArtifactApiMetadata.unavailable(groupId, artifactId, version, msg);
        }

        if (artifactResolver == null) {
            return metadataExtractor.extractFromLocalRepository(
                    resolverConfiguration.localRepositoryPath(), groupId, artifactId, version
            );
        }

        ArtifactCoordinate coord = new ArtifactCoordinate(groupId, artifactId, "jar", "", version);
        ArtifactResolutionResult resolution = artifactResolver.resolveArtifact(coord, resolverConfiguration);
        if (!resolution.isResolved()) {
            String msg = "role=" + role
                    + ", coordinates=" + coord.coordinates()
                    + ", status=" + resolution.status()
                    + ", cachedLocally=" + resolution.cachedLocally()
                    + ", failureCategory=" + resolution.failureCategory()
                    + ", message=" + nullSafe(resolution.message());
            diagnostics.add(new DiagnosticResponse(coord.coordinates(), "WARNING", msg));
            return ArtifactApiMetadata.unavailable(groupId, artifactId, version, msg);
        }

        diagnostics.add(new DiagnosticResponse(
                coord.coordinates(),
                "INFO",
                "role=" + role
                        + ", coordinates=" + coord.coordinates()
                        + ", status=" + resolution.status()
                        + ", cachedLocally=" + resolution.cachedLocally()
        ));
        return metadataExtractor.extractFromJar(resolution.resolvedPath(), groupId, artifactId, version);
    }

    public ApiCompatibilityAnalysisResult analyzeWithMetadata(
            SourceCodeAnalysisResult sourceResult,
            List<DependencyApiPair> pairs
    ) {
        List<DiagnosticResponse> diagnostics = new ArrayList<>();
        if (pairs == null || pairs.isEmpty()) {
            return ApiCompatibilityAnalysisResult.empty("NO_VERSION_CHANGES", diagnostics);
        }
        if (sourceResult == null || sourceResult.files().isEmpty()) {
            diagnostics.add(new DiagnosticResponse("", "INFO",
                    "No parsed Java source files available for API usage analysis."));
            List<ApiCompatibilityFinding> metadataFindings = new ArrayList<>();
            for (DependencyApiPair pair : pairs) {
                if (!pair.isComplete()) {
                    metadataFindings.add(buildInsufficientMetadataFinding(pair));
                }
            }
            return buildResult("NO_SOURCE_FILES", pairs.size(), 0, metadataFindings, diagnostics);
        }

        Map<String, ApiCompatibilityFinding> findingsBySignature = new LinkedHashMap<>();
        List<DependencyApiPair> completePairs = new ArrayList<>();

        for (DependencyApiPair pair : pairs) {
            if (!pair.isComplete()) {
                ApiCompatibilityFinding f = buildInsufficientMetadataFinding(pair);
                findingsBySignature.putIfAbsent(f.signatureHash(), f);
                diagnostics.add(new DiagnosticResponse(
                        pair.versionlessKey(),
                        "WARNING",
                        "API metadata unavailable for " + pair.versionlessKey()
                                + " (" + pair.originalVersion() + " -> " + pair.upgradedVersion() + ")."
                ));
            } else {
                completePairs.add(pair);
            }
        }

        // Index classes and unique packages from original artifacts for accurate ownership mapping.
        Map<String, List<DependencyApiPair>> classOwners = new LinkedHashMap<>();
        Map<String, List<DependencyApiPair>> packageOwners = new LinkedHashMap<>();
        for (DependencyApiPair pair : completePairs) {
            for (String className : pair.original().classes().keySet()) {
                classOwners.computeIfAbsent(className, k -> new ArrayList<>()).add(pair);
            }
            for (String pkg : pair.original().packages()) {
                packageOwners.computeIfAbsent(pkg, k -> new ArrayList<>()).add(pair);
            }
        }

        Set<String> reportedMissingClassByFileAndDep = new HashSet<>();

        for (ParsedSourceFile file : sourceResult.files()) {
            for (SourceReference ref : file.references()) {
                processReference(ref, classOwners, packageOwners, findingsBySignature, reportedMissingClassByFileAndDep);
            }
        }

        List<ApiCompatibilityFinding> sortedFindings = new ArrayList<>(findingsBySignature.values());
        sortedFindings.sort(Comparator
                .comparing((ApiCompatibilityFinding f) -> severityRank(f.compatibilityStatus()))
                .thenComparing(f -> nullSafe(f.groupId()))
                .thenComparing(f -> nullSafe(f.artifactId()))
                .thenComparing(f -> nullSafe(f.sourceFile()))
                .thenComparing(f -> f.lineNumber() == null ? 0 : f.lineNumber())
                .thenComparing(f -> nullSafe(f.affectedClass()))
                .thenComparing(f -> nullSafe(f.affectedMember())));

        String status;
        if (completePairs.isEmpty()) {
            status = "INSUFFICIENT_EVIDENCE";
        } else if (completePairs.size() < pairs.size()) {
            status = "PARTIAL";
        } else {
            status = "COMPLETED";
        }

        return buildResult(status, pairs.size(), sourceResult.files().size(), sortedFindings, diagnostics);
    }

    private void processReference(
            SourceReference ref,
            Map<String, List<DependencyApiPair>> classOwners,
            Map<String, List<DependencyApiPair>> packageOwners,
            Map<String, ApiCompatibilityFinding> findingsBySignature,
            Set<String> reportedMissingClassByFileAndDep
    ) {
        if (ref.kind() == SourceReferenceKind.IMPORT && ref.memberName() != null && "*".equals(ref.memberName())
                && !ref.resolved()) {
            // Wildcard package import: only note as UNRESOLVED if package belongs uniquely to a changed dependency.
            List<DependencyApiPair> owners = packageOwners.get(ref.packageName());
            if (owners != null && owners.size() == 1) {
                DependencyApiPair owner = owners.get(0);
                addFinding(findingsBySignature, createFinding(
                        ApiFindingType.UNRESOLVED_REFERENCE,
                        owner,
                        ref.packageName() + ".*",
                        null,
                        ref.sourceFile(),
                        ref.lineNumber(),
                        CompatibilityStatus.UNRESOLVED,
                        ConfidenceLevel.LOW,
                        "Wildcard import targets package " + ref.packageName() + " from " + owner.versionlessKey()
                                + "; exact referenced classes could not be confirmed from import alone.",
                        List.of("raw=" + nullSafe(ref.rawExpression()))
                ));
            }
            return;
        }

        String targetClass = ref.resolvedTypeName() != null ? ref.resolvedTypeName() : ref.ownerTypeName();
        if (targetClass == null || targetClass.isBlank()) {
            return;
        }

        List<DependencyApiPair> owners = classOwners.get(targetClass);
        if (owners == null || owners.isEmpty()) {
            // Not owned by any changed dependency's original JAR.
            // Only flag unresolved if the reference explicitly belongs to a package owned by a single changed dependency.
            if (!ref.resolved() && ref.packageName() != null && !ref.packageName().isBlank()) {
                List<DependencyApiPair> pkgOwners = packageOwners.get(ref.packageName());
                if (pkgOwners != null && pkgOwners.size() == 1) {
                    DependencyApiPair owner = pkgOwners.get(0);
                    addFinding(findingsBySignature, createFinding(
                            ApiFindingType.UNRESOLVED_REFERENCE,
                            owner,
                            targetClass,
                            ref.memberName(),
                            ref.sourceFile(),
                            ref.lineNumber(),
                            CompatibilityStatus.UNRESOLVED,
                            ConfidenceLevel.LOW,
                            "Unresolved reference to " + targetClass
                                    + (ref.memberName() != null ? "#" + ref.memberName() : "")
                                    + " in package owned by " + owner.versionlessKey() + ".",
                            List.of("kind=" + ref.kind(), "raw=" + nullSafe(ref.rawExpression()))
                    ));
                }
            }
            return;
        }

        if (owners.size() > 1) {
            // Ambiguous ownership across multiple changed dependencies — do not guess.
            for (DependencyApiPair owner : owners) {
                addFinding(findingsBySignature, createFinding(
                        ApiFindingType.UNRESOLVED_REFERENCE,
                        owner,
                        targetClass,
                        ref.memberName(),
                        ref.sourceFile(),
                        ref.lineNumber(),
                        CompatibilityStatus.UNRESOLVED,
                        ConfidenceLevel.LOW,
                        "Class " + targetClass + " appears in multiple changed dependencies; ownership is ambiguous.",
                        List.of("kind=" + ref.kind(), "candidate=" + owner.versionlessKey())
                ));
            }
            return;
        }

        DependencyApiPair owner = owners.get(0);
        ClassApiMetadata origClass = owner.original().classes().get(targetClass);
        ClassApiMetadata upgClass = owner.upgraded().classes().get(targetClass);

        // A. Class availability & relocation check.
        if (upgClass == null) {
            String dedupKey = owner.versionlessKey() + "|" + ref.sourceFile() + "|" + targetClass;
            if (reportedMissingClassByFileAndDep.add(dedupKey)
                    || ref.kind() == SourceReferenceKind.IMPORT
                    || ref.kind() == SourceReferenceKind.CONSTRUCTOR_INVOCATION) {
                String relocatedTo = findRelocatedClass(owner.upgraded(), origClass);
                if (relocatedTo != null) {
                    addFinding(findingsBySignature, createFinding(
                            ApiFindingType.CLASS_RELOCATED,
                            owner,
                            targetClass,
                            null,
                            ref.sourceFile(),
                            ref.lineNumber(),
                            CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                            ConfidenceLevel.HIGH,
                            "Class " + targetClass + " was removed in " + owner.versionlessKey() + ":"
                                    + owner.upgradedVersion() + " and a class with the same simple name exists at "
                                    + relocatedTo + ".",
                            List.of(
                                    "originalClass=" + targetClass,
                                    "relocatedCandidate=" + relocatedTo,
                                    "referenceKind=" + ref.kind()
                            )
                    ));
                } else {
                    addFinding(findingsBySignature, createFinding(
                            ApiFindingType.CLASS_REMOVED,
                            owner,
                            targetClass,
                            null,
                            ref.sourceFile(),
                            ref.lineNumber(),
                            CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                            ConfidenceLevel.HIGH,
                            "Class " + targetClass + " existed in " + owner.versionlessKey() + ":"
                                    + owner.originalVersion() + " but is missing in " + owner.upgradedVersion() + ".",
                            List.of("originalClass=" + targetClass, "referenceKind=" + ref.kind())
                    ));
                }
            }
            return;
        }

        // B. Member-level checks when class exists in both versions.
        switch (ref.kind()) {
            case IMPORT, TYPE_REFERENCE, QUALIFIED_TYPE_REFERENCE, ANNOTATION -> addFinding(
                    findingsBySignature,
                    createFinding(
                            ApiFindingType.API_COMPATIBLE,
                            owner,
                            targetClass,
                            null,
                            ref.sourceFile(),
                            ref.lineNumber(),
                            CompatibilityStatus.COMPATIBLE,
                            ConfidenceLevel.HIGH,
                            "Class " + targetClass + " is present in both " + owner.originalVersion()
                                    + " and " + owner.upgradedVersion() + ".",
                            List.of("referenceKind=" + ref.kind())
                    )
            );
            case CONSTRUCTOR_INVOCATION -> checkConstructor(owner, origClass, upgClass, ref, findingsBySignature);
            case METHOD_INVOCATION -> checkMethod(owner, origClass, upgClass, ref, findingsBySignature);
            case FIELD_ACCESS -> checkField(owner, origClass, upgClass, ref, findingsBySignature);
        }
    }

    private void checkConstructor(
            DependencyApiPair owner,
            ClassApiMetadata origClass,
            ClassApiMetadata upgClass,
            SourceReference ref,
            Map<String, ApiCompatibilityFinding> findingsBySignature
    ) {
        int argCount = ref.argumentCount() == null ? -1 : ref.argumentCount();
        List<String> argTypes = ref.argumentTypes();
        List<MethodApiMetadata> origMatches = findMatchingConstructors(origClass, argCount, argTypes);
        List<MethodApiMetadata> upgMatches = findMatchingConstructors(upgClass, argCount, argTypes);
        String memberLabel = formatCallLabel("<init>", argCount, argTypes);

        if (origMatches.isEmpty()) {
            return;
        }
        if (!upgMatches.isEmpty()) {
            boolean origHasPublic = origMatches.stream().anyMatch(MethodApiMetadata::isPublic);
            boolean upgHasPublic = upgMatches.stream().anyMatch(MethodApiMetadata::isPublic);
            if (origHasPublic && !upgHasPublic) {
                addFinding(findingsBySignature, createFinding(
                        ApiFindingType.CONSTRUCTOR_REMOVED,
                        owner,
                        origClass.className(),
                        memberLabel,
                        ref.sourceFile(),
                        ref.lineNumber(),
                        CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                        ConfidenceLevel.HIGH,
                        "Constructor " + origClass.simpleName() + " visibility was reduced from public to protected in "
                                + owner.upgradedVersion() + ".",
                        List.of(
                                "reason=VISIBILITY_REDUCED",
                                "originalDescriptor=" + origMatches.get(0).descriptor(),
                                "upgradedDescriptor=" + upgMatches.get(0).descriptor(),
                                "raw=" + nullSafe(ref.rawExpression())
                        )
                ));
                return;
            }
            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.API_COMPATIBLE,
                    owner,
                    origClass.className(),
                    memberLabel,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.COMPATIBLE,
                    ConfidenceLevel.HIGH,
                    "Constructor " + origClass.simpleName() + " matching " + memberLabel + " is present in both versions.",
                    List.of("raw=" + nullSafe(ref.rawExpression()))
            ));
            return;
        }

        boolean hasSameArityOverloadInUpg = upgClass.constructors().stream()
                .anyMatch(c -> c.isAccessibleOutsidePackage() && (c.parameterCount() == argCount || c.isVarargs()));
        if (hasUnknownArgType(argTypes) && hasSameArityOverloadInUpg) {
            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.UNRESOLVED_REFERENCE,
                    owner,
                    origClass.className(),
                    memberLabel,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.INSUFFICIENT_EVIDENCE,
                    ConfidenceLevel.UNKNOWN,
                    "Constructor overload matching for " + origClass.simpleName() + " could not be confirmed because argument types were unresolved.",
                    List.of("reason=UNRESOLVED_ARGUMENT_TYPES", "raw=" + nullSafe(ref.rawExpression()))
            ));
            return;
        }

        String reason = hasSameArityOverloadInUpg ? "PARAMETER_TYPE_MISMATCH" : "CONSTRUCTOR_REMOVED";
        addFinding(findingsBySignature, createFinding(
                ApiFindingType.CONSTRUCTOR_REMOVED,
                owner,
                origClass.className(),
                memberLabel,
                ref.sourceFile(),
                ref.lineNumber(),
                CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                ConfidenceLevel.HIGH,
                "Constructor " + origClass.simpleName() + " matching " + memberLabel + " existed in "
                        + owner.originalVersion() + " but is missing or incompatible in " + owner.upgradedVersion() + ".",
                List.of(
                        "reason=" + reason,
                        "originalDescriptor=" + origMatches.get(0).descriptor(),
                        "originalConstructors=" + origClass.constructors().size(),
                        "upgradedConstructors=" + upgClass.constructors().size(),
                        "raw=" + nullSafe(ref.rawExpression())
                )
        ));
    }

    private void checkMethod(
            DependencyApiPair owner,
            ClassApiMetadata origClass,
            ClassApiMetadata upgClass,
            SourceReference ref,
            Map<String, ApiCompatibilityFinding> findingsBySignature
    ) {
        String methodName = ref.memberName();
        int argCount = ref.argumentCount() == null ? -1 : ref.argumentCount();
        List<String> argTypes = ref.argumentTypes();
        if (methodName == null || methodName.isBlank()) {
            return;
        }
        String memberLabel = formatCallLabel(methodName, argCount, argTypes);

        MethodHierarchySearch origSearch = searchMethodsInHierarchy(owner.original(), origClass, methodName, argCount, argTypes);
        if (origSearch.matches().isEmpty()) {
            // Method wasn't directly found in original JAR metadata (likely inherited from JDK or another dep).
            return;
        }
        MethodHierarchySearch upgSearch = searchMethodsInHierarchy(owner.upgraded(), upgClass, methodName, argCount, argTypes);

        if (!upgSearch.matches().isEmpty()) {
            List<MethodApiMetadata> origMatches = origSearch.matches();
            List<MethodApiMetadata> upgMatches = upgSearch.matches();

            // 1. Visibility reduction check (public -> protected).
            boolean origHasPublic = origMatches.stream().anyMatch(MethodApiMetadata::isPublic);
            boolean upgHasPublic = upgMatches.stream().anyMatch(MethodApiMetadata::isPublic);
            if (origHasPublic && !upgHasPublic) {
                addFinding(findingsBySignature, createFinding(
                        ApiFindingType.METHOD_REMOVED,
                        owner,
                        origClass.className(),
                        memberLabel,
                        ref.sourceFile(),
                        ref.lineNumber(),
                        CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                        ConfidenceLevel.HIGH,
                        "Method " + origClass.className() + "#" + methodName + " visibility was reduced from public to protected in "
                                + owner.upgradedVersion() + ".",
                        List.of(
                                "reason=VISIBILITY_REDUCED",
                                "originalDescriptor=" + origMatches.get(0).descriptor(),
                                "upgradedDescriptor=" + upgMatches.get(0).descriptor(),
                                "raw=" + nullSafe(ref.rawExpression())
                        )
                ));
                return;
            }

            // 2. Static vs instance modifier change check.
            boolean origAnySameKind = origMatches.stream().anyMatch(m -> m.isStatic() == ref.staticTarget());
            boolean upgAnySameKind = upgMatches.stream().anyMatch(m -> m.isStatic() == ref.staticTarget());
            boolean unambiguousKindFlip = origMatches.size() == 1 && upgMatches.size() == 1
                    && origMatches.get(0).isStatic() != upgMatches.get(0).isStatic();
            if (unambiguousKindFlip || (origAnySameKind && !upgAnySameKind)) {
                addFinding(findingsBySignature, createFinding(
                        ApiFindingType.METHOD_REMOVED,
                        owner,
                        origClass.className(),
                        memberLabel,
                        ref.sourceFile(),
                        ref.lineNumber(),
                        CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                        ConfidenceLevel.HIGH,
                        "Method " + origClass.className() + "#" + methodName + " changed static/instance modifier in "
                                + owner.upgradedVersion() + ".",
                        List.of(
                                "reason=STATIC_MODIFIER_CHANGED",
                                "originalDescriptor=" + origMatches.get(0).descriptor(),
                                "upgradedDescriptor=" + upgMatches.get(0).descriptor(),
                                "originalStatic=" + origMatches.get(0).isStatic(),
                                "upgradedStatic=" + upgMatches.get(0).isStatic(),
                                "raw=" + nullSafe(ref.rawExpression())
                        )
                ));
                return;
            }

            // 3. Return-type incompatibility check.
            boolean returnTypeCompatible = false;
            for (MethodApiMetadata om : origMatches) {
                String origRet = om.returnType();
                for (MethodApiMetadata um : upgMatches) {
                    if (origRet.equals(um.returnType())) {
                        returnTypeCompatible = true;
                        break;
                    }
                }
                if (returnTypeCompatible) {
                    break;
                }
            }
            if (!returnTypeCompatible) {
                addFinding(findingsBySignature, createFinding(
                        ApiFindingType.METHOD_REMOVED,
                        owner,
                        origClass.className(),
                        memberLabel,
                        ref.sourceFile(),
                        ref.lineNumber(),
                        CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                        ConfidenceLevel.HIGH,
                        "Method " + origClass.className() + "#" + methodName + " changed return type from "
                                + origMatches.get(0).returnType() + " to " + upgMatches.get(0).returnType()
                                + " in " + owner.upgradedVersion() + ".",
                        List.of(
                                "reason=RETURN_TYPE_CHANGED",
                                "originalReturnType=" + origMatches.get(0).returnType(),
                                "upgradedReturnType=" + upgMatches.get(0).returnType(),
                                "originalDescriptor=" + origMatches.get(0).descriptor(),
                                "upgradedDescriptor=" + upgMatches.get(0).descriptor(),
                                "raw=" + nullSafe(ref.rawExpression())
                        )
                ));
                return;
            }

            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.API_COMPATIBLE,
                    owner,
                    origClass.className(),
                    memberLabel,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.COMPATIBLE,
                    ConfidenceLevel.HIGH,
                    "Method " + origClass.className() + "#" + methodName + " matching " + memberLabel
                            + " is present and compatible in both versions.",
                    List.of("raw=" + nullSafe(ref.rawExpression()))
            ));
            return;
        }

        boolean hasSameNameOverloadInUpg = hasMethodNameInHierarchy(owner.upgraded(), upgClass, methodName);
        if (hasUnknownArgType(argTypes) && hasSameNameOverloadInUpg) {
            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.UNRESOLVED_REFERENCE,
                    owner,
                    origClass.className(),
                    memberLabel,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.INSUFFICIENT_EVIDENCE,
                    ConfidenceLevel.UNKNOWN,
                    "Method overload resolution for " + origClass.className() + "#" + methodName
                            + " could not be confirmed because argument types were unresolved.",
                    List.of("reason=UNRESOLVED_ARGUMENT_TYPES", "raw=" + nullSafe(ref.rawExpression()))
            ));
            return;
        }

        if (upgSearch.hierarchyComplete()) {
            String reason = hasSameNameOverloadInUpg ? "PARAMETER_TYPE_MISMATCH" : "METHOD_REMOVED";
            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.METHOD_REMOVED,
                    owner,
                    origClass.className(),
                    memberLabel,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                    ConfidenceLevel.HIGH,
                    "Method " + origClass.className() + "#" + methodName + " matching " + memberLabel
                            + " existed in " + owner.originalVersion() + " but is missing or incompatible in "
                            + owner.upgradedVersion() + ".",
                    List.of(
                            "reason=" + reason,
                            "hierarchyComplete=true",
                            "originalDescriptor=" + origSearch.matches().get(0).descriptor(),
                            "raw=" + nullSafe(ref.rawExpression())
                    )
            ));
        } else {
            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.METHOD_REMOVED,
                    owner,
                    origClass.className(),
                    memberLabel,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.POTENTIAL_BREAKING_CHANGE,
                    ConfidenceLevel.MEDIUM,
                    "Method " + origClass.className() + "#" + methodName + " matching " + memberLabel
                            + " was found in " + owner.originalVersion()
                            + " but not in inspected classes of " + owner.upgradedVersion()
                            + "; hierarchy extends external type(s) so inheritance could not be ruled out.",
                    List.of("hierarchyComplete=false", "raw=" + nullSafe(ref.rawExpression()))
            ));
        }
    }

    private void checkField(
            DependencyApiPair owner,
            ClassApiMetadata origClass,
            ClassApiMetadata upgClass,
            SourceReference ref,
            Map<String, ApiCompatibilityFinding> findingsBySignature
    ) {
        String fieldName = ref.memberName();
        if (fieldName == null || fieldName.isBlank()) {
            return;
        }
        boolean origHas = hasFieldInHierarchy(owner.original(), origClass, fieldName);
        HierarchySearchResult upgSearch = searchFieldInHierarchy(owner.upgraded(), upgClass, fieldName);

        if (!origHas) {
            return;
        }
        if (upgSearch.found()) {
            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.API_COMPATIBLE,
                    owner,
                    origClass.className(),
                    fieldName,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.COMPATIBLE,
                    ConfidenceLevel.HIGH,
                    "Field " + origClass.className() + "." + fieldName + " is present in both versions.",
                    List.of("raw=" + nullSafe(ref.rawExpression()))
            ));
        } else if (upgSearch.hierarchyComplete()) {
            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.FIELD_REMOVED,
                    owner,
                    origClass.className(),
                    fieldName,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.CONFIRMED_BREAKING_CHANGE,
                    ConfidenceLevel.HIGH,
                    "Field " + origClass.className() + "." + fieldName + " existed in "
                            + owner.originalVersion() + " but is missing in " + owner.upgradedVersion() + ".",
                    List.of("hierarchyComplete=true", "raw=" + nullSafe(ref.rawExpression()))
            ));
        } else {
            addFinding(findingsBySignature, createFinding(
                    ApiFindingType.FIELD_REMOVED,
                    owner,
                    origClass.className(),
                    fieldName,
                    ref.sourceFile(),
                    ref.lineNumber(),
                    CompatibilityStatus.POTENTIAL_BREAKING_CHANGE,
                    ConfidenceLevel.MEDIUM,
                    "Field " + origClass.className() + "." + fieldName + " was found in "
                            + owner.originalVersion() + " but not in inspected classes of " + owner.upgradedVersion()
                            + "; hierarchy extends external type(s).",
                    List.of("hierarchyComplete=false", "raw=" + nullSafe(ref.rawExpression()))
            ));
        }
    }

    private record MethodHierarchySearch(List<MethodApiMetadata> matches, boolean hierarchyComplete) {
    }

    private static final Map<String, String> PRIMITIVE_TO_WRAPPER = Map.of(
            "boolean", "java.lang.Boolean",
            "byte", "java.lang.Byte",
            "short", "java.lang.Short",
            "char", "java.lang.Character",
            "int", "java.lang.Integer",
            "long", "java.lang.Long",
            "float", "java.lang.Float",
            "double", "java.lang.Double"
    );

    private static final Set<String> PRIMITIVE_NAMES = PRIMITIVE_TO_WRAPPER.keySet();

    private List<MethodApiMetadata> findMatchingConstructors(
            ClassApiMetadata cls,
            int argCount,
            List<String> argTypes
    ) {
        List<MethodApiMetadata> exact = new ArrayList<>();
        List<MethodApiMetadata> varargs = new ArrayList<>();
        for (MethodApiMetadata ctor : cls.constructors()) {
            if (!ctor.isAccessibleOutsidePackage()) {
                continue;
            }
            if (argCount < 0) {
                exact.add(ctor);
                continue;
            }
            if (matchesExactCall(ctor, argCount, argTypes)) {
                exact.add(ctor);
            } else if (matchesVarargsCall(ctor, argCount, argTypes)) {
                varargs.add(ctor);
            }
        }
        return !exact.isEmpty() ? exact : varargs;
    }

    private MethodHierarchySearch searchMethodsInHierarchy(
            ArtifactApiMetadata jar,
            ClassApiMetadata start,
            String name,
            int argCount,
            List<String> argTypes
    ) {
        boolean complete = true;
        List<MethodApiMetadata> exactMatches = new ArrayList<>();
        List<MethodApiMetadata> varargsMatches = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Deque<ClassApiMetadata> queue = new ArrayDeque<>();
        queue.add(start);

        while (!queue.isEmpty()) {
            ClassApiMetadata current = queue.poll();
            if (!visited.add(current.className())) {
                continue;
            }
            for (MethodApiMetadata m : current.methods()) {
                if (!m.name().equals(name) || !m.isAccessibleOutsidePackage()) {
                    continue;
                }
                if (argCount < 0 || matchesExactCall(m, argCount, argTypes)) {
                    exactMatches.add(m);
                } else if (matchesVarargsCall(m, argCount, argTypes)) {
                    varargsMatches.add(m);
                }
            }
            String sup = current.superClass();
            if (sup != null && !"java.lang.Object".equals(sup)) {
                ClassApiMetadata supMeta = jar.classes().get(sup);
                if (supMeta != null) {
                    queue.add(supMeta);
                } else {
                    complete = false;
                }
            }
            for (String iface : current.interfaces()) {
                ClassApiMetadata ifaceMeta = jar.classes().get(iface);
                if (ifaceMeta != null) {
                    queue.add(ifaceMeta);
                } else {
                    complete = false;
                }
            }
        }
        List<MethodApiMetadata> best = !exactMatches.isEmpty() ? exactMatches : varargsMatches;
        return new MethodHierarchySearch(best, complete);
    }

    private boolean hasMethodNameInHierarchy(ArtifactApiMetadata jar, ClassApiMetadata start, String name) {
        Set<String> visited = new HashSet<>();
        Deque<ClassApiMetadata> queue = new ArrayDeque<>();
        queue.add(start);
        while (!queue.isEmpty()) {
            ClassApiMetadata current = queue.poll();
            if (!visited.add(current.className())) {
                continue;
            }
            for (MethodApiMetadata m : current.methods()) {
                if (m.name().equals(name) && m.isAccessibleOutsidePackage()) {
                    return true;
                }
            }
            String sup = current.superClass();
            if (sup != null && !"java.lang.Object".equals(sup)) {
                ClassApiMetadata supMeta = jar.classes().get(sup);
                if (supMeta != null) {
                    queue.add(supMeta);
                }
            }
            for (String iface : current.interfaces()) {
                ClassApiMetadata ifaceMeta = jar.classes().get(iface);
                if (ifaceMeta != null) {
                    queue.add(ifaceMeta);
                }
            }
        }
        return false;
    }

    private boolean matchesExactCall(MethodApiMetadata method, int argCount, List<String> argTypes) {
        List<String> paramTypes = method.parameterTypes();
        if (paramTypes.size() != argCount) {
            return false;
        }
        if (argTypes == null || argTypes.isEmpty()) {
            return true;
        }
        if (argTypes.size() != argCount) {
            return false;
        }
        for (int i = 0; i < argCount; i++) {
            if (!typeMatches(argTypes.get(i), paramTypes.get(i))) {
                return false;
            }
        }
        return true;
    }

    private boolean matchesVarargsCall(MethodApiMetadata method, int argCount, List<String> argTypes) {
        if (!method.isVarargs()) {
            return false;
        }
        List<String> paramTypes = method.parameterTypes();
        if (paramTypes.isEmpty()) {
            return false;
        }
        int fixedCount = paramTypes.size() - 1;
        if (argCount < fixedCount) {
            return false;
        }
        if (argTypes == null || argTypes.isEmpty()) {
            return true;
        }
        for (int i = 0; i < fixedCount && i < argTypes.size(); i++) {
            if (!typeMatches(argTypes.get(i), paramTypes.get(i))) {
                return false;
            }
        }
        String varargArrayType = paramTypes.get(fixedCount);
        String varargElemType = varargArrayType.endsWith("[]")
                ? varargArrayType.substring(0, varargArrayType.length() - 2)
                : varargArrayType;
        // Single array passed directly to varargs slot.
        if (argCount == paramTypes.size() && argTypes.size() == argCount
                && typeMatches(argTypes.get(fixedCount), varargArrayType)) {
            return true;
        }
        for (int i = fixedCount; i < argTypes.size(); i++) {
            if (!typeMatches(argTypes.get(i), varargElemType)) {
                return false;
            }
        }
        return true;
    }

    private boolean typeMatches(String callArgType, String paramType) {
        if (callArgType == null || "?".equals(callArgType) || paramType == null || "?".equals(paramType)) {
            return true;
        }
        if ("null".equals(callArgType)) {
            return !PRIMITIVE_NAMES.contains(paramType);
        }
        if (callArgType.equals(paramType)) {
            return true;
        }
        if ("java.lang.Object".equals(paramType) && !PRIMITIVE_NAMES.contains(callArgType)) {
            return true;
        }
        // Boxing/unboxing compatibility between primitive and its java.lang wrapper.
        String wrapper = PRIMITIVE_TO_WRAPPER.get(callArgType);
        if (wrapper != null && (wrapper.equals(paramType) || "java.lang.Object".equals(paramType))) {
            return true;
        }
        String paramWrapper = PRIMITIVE_TO_WRAPPER.get(paramType);
        if (paramWrapper != null && paramWrapper.equals(callArgType)) {
            return true;
        }
        // Primitive widening conversions.
        return isPrimitiveWidening(callArgType, paramType);
    }

    private static boolean isPrimitiveWidening(String from, String to) {
        return switch (from) {
            case "byte" -> Set.of("short", "int", "long", "float", "double").contains(to);
            case "short", "char" -> Set.of("int", "long", "float", "double").contains(to);
            case "int" -> Set.of("long", "float", "double").contains(to);
            case "long" -> Set.of("float", "double").contains(to);
            case "float" -> "double".equals(to);
            default -> false;
        };
    }

    private static boolean hasUnknownArgType(List<String> argTypes) {
        if (argTypes == null) {
            return false;
        }
        for (String t : argTypes) {
            if (t == null || "?".equals(t)) {
                return true;
            }
        }
        return false;
    }

    private static String formatCallLabel(String name, int argCount, List<String> argTypes) {
        if (argTypes != null && !argTypes.isEmpty()) {
            return name + "(" + String.join(", ", argTypes) + ")";
        }
        return name + "(" + (argCount >= 0 ? argCount + " args" : "?") + ")";
    }

    private boolean hasFieldInHierarchy(ArtifactApiMetadata jar, ClassApiMetadata start, String name) {
        return searchFieldInHierarchy(jar, start, name).found();
    }

    private HierarchySearchResult searchFieldInHierarchy(ArtifactApiMetadata jar, ClassApiMetadata start, String name) {
        boolean complete = true;
        Set<String> visited = new HashSet<>();
        Deque<ClassApiMetadata> queue = new ArrayDeque<>();
        queue.add(start);

        while (!queue.isEmpty()) {
            ClassApiMetadata current = queue.poll();
            if (!visited.add(current.className())) {
                continue;
            }
            for (FieldApiMetadata f : current.fields()) {
                if (f.name().equals(name) && f.isAccessibleOutsidePackage()) {
                    return new HierarchySearchResult(true, complete);
                }
            }
            String sup = current.superClass();
            if (sup != null && !"java.lang.Object".equals(sup)) {
                ClassApiMetadata supMeta = jar.classes().get(sup);
                if (supMeta != null) {
                    queue.add(supMeta);
                } else {
                    complete = false;
                }
            }
            for (String iface : current.interfaces()) {
                ClassApiMetadata ifaceMeta = jar.classes().get(iface);
                if (ifaceMeta != null) {
                    queue.add(ifaceMeta);
                } else {
                    complete = false;
                }
            }
        }
        return new HierarchySearchResult(false, complete);
    }

    private String findRelocatedClass(ArtifactApiMetadata upgraded, ClassApiMetadata originalClass) {
        String simple = originalClass.simpleName();
        List<String> matches = new ArrayList<>();
        for (ClassApiMetadata candidate : upgraded.classes().values()) {
            if (candidate.isPublic() && candidate.simpleName().equals(simple)
                    && !candidate.className().equals(originalClass.className())) {
                matches.add(candidate.className());
            }
        }
        matches.sort(String::compareTo);
        return matches.isEmpty() ? null : matches.get(0);
    }

    private ApiCompatibilityFinding buildInsufficientMetadataFinding(DependencyApiPair pair) {
        List<String> evidence = new ArrayList<>();
        if (!pair.original().available()) {
            evidence.add("originalUnavailable=" + nullSafe(pair.original().diagnostic()));
        }
        if (!pair.upgraded().available()) {
            evidence.add("upgradedUnavailable=" + nullSafe(pair.upgraded().diagnostic()));
        }
        return createFinding(
                ApiFindingType.INSUFFICIENT_METADATA,
                pair,
                null,
                null,
                null,
                null,
                CompatibilityStatus.INSUFFICIENT_EVIDENCE,
                ConfidenceLevel.UNKNOWN,
                "API metadata was unavailable for " + pair.versionlessKey()
                        + " (" + pair.originalVersion() + " -> " + pair.upgradedVersion()
                        + "); compatibility could not be verified.",
                evidence
        );
    }

    private ApiCompatibilityFinding createFinding(
            ApiFindingType type,
            DependencyApiPair pair,
            String affectedClass,
            String affectedMember,
            String sourceFile,
            Integer lineNumber,
            CompatibilityStatus status,
            ConfidenceLevel confidence,
            String explanation,
            List<String> evidence
    ) {
        String canonical = String.join("|",
                type.name(),
                nullSafe(pair.groupId()),
                nullSafe(pair.artifactId()),
                nullSafe(pair.originalVersion()),
                nullSafe(pair.upgradedVersion()),
                nullSafe(affectedClass),
                nullSafe(affectedMember),
                nullSafe(sourceFile),
                lineNumber == null ? "" : String.valueOf(lineNumber),
                status.name()
        );
        String hash = sha256(canonical);
        String findingId = "api-" + hash.substring(0, 16);
        return new ApiCompatibilityFinding(
                findingId,
                type,
                pair.groupId(),
                pair.artifactId(),
                pair.originalVersion(),
                pair.upgradedVersion(),
                affectedClass,
                affectedMember,
                sourceFile,
                lineNumber,
                status,
                confidence,
                explanation,
                evidence,
                hash
        );
    }

    private void addFinding(Map<String, ApiCompatibilityFinding> map, ApiCompatibilityFinding finding) {
        map.putIfAbsent(finding.signatureHash(), finding);
    }

    private ApiCompatibilityAnalysisResult buildResult(
            String status,
            int analyzedDeps,
            int sourceFiles,
            List<ApiCompatibilityFinding> findings,
            List<DiagnosticResponse> diagnostics
    ) {
        int confirmed = 0, potential = 0, compatible = 0, unresolved = 0, insufficient = 0;
        for (ApiCompatibilityFinding f : findings) {
            switch (f.compatibilityStatus()) {
                case CONFIRMED_BREAKING_CHANGE -> confirmed++;
                case POTENTIAL_BREAKING_CHANGE -> potential++;
                case COMPATIBLE -> compatible++;
                case UNRESOLVED -> unresolved++;
                case INSUFFICIENT_EVIDENCE -> insufficient++;
            }
        }
        return new ApiCompatibilityAnalysisResult(
                status,
                analyzedDeps,
                sourceFiles,
                findings,
                confirmed,
                potential,
                compatible,
                unresolved,
                insufficient,
                diagnostics
        );
    }

    private static int severityRank(CompatibilityStatus status) {
        return switch (status) {
            case CONFIRMED_BREAKING_CHANGE -> 0;
            case POTENTIAL_BREAKING_CHANGE -> 1;
            case INSUFFICIENT_EVIDENCE -> 2;
            case UNRESOLVED -> 3;
            case COMPATIBLE -> 4;
        };
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private record HierarchySearchResult(boolean found, boolean hierarchyComplete) {
    }

    public record DependencyVersionChange(
            String groupId,
            String artifactId,
            String originalVersion,
            String upgradedVersion
    ) {
    }

    public record DependencyApiPair(
            String groupId,
            String artifactId,
            String originalVersion,
            String upgradedVersion,
            ArtifactApiMetadata original,
            ArtifactApiMetadata upgraded
    ) {
        public boolean isComplete() {
            return original != null && original.available() && upgraded != null && upgraded.available();
        }

        public String versionlessKey() {
            return Objects.toString(groupId, "") + ":" + Objects.toString(artifactId, "");
        }
    }
}
