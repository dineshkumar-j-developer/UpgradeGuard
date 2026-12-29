package com.upgradeguard.dependency.discovery;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

@Component
public class MavenBuildContextGenerator {

    public static final int DEFAULT_MAX_CONTEXTS = 32;
    private static final String DEFAULT_JDK_VERSION = "21";

    private final MavenProfileActivationEvaluator activationEvaluator;

    public MavenBuildContextGenerator() {
        this(new MavenProfileActivationEvaluator());
    }

    @Autowired
    public MavenBuildContextGenerator(
            MavenProfileActivationEvaluator activationEvaluator
    ) {
        this.activationEvaluator = Objects.requireNonNull(
                activationEvaluator,
                "activationEvaluator must not be null"
        );
    }

    public BuildContextGenerationResult generate(
            List<MavenProfileDefinition> profiles
    ) {
        return generate(profiles, null, DEFAULT_MAX_CONTEXTS);
    }

    public BuildContextGenerationResult generate(
            List<MavenProfileDefinition> profiles,
            Path projectDirectory,
            int maxContexts
    ) {
        if (maxContexts < 1) {
            throw new IllegalArgumentException(
                    "maxContexts must be at least 1"
            );
        }

        List<MavenProfileDefinition> safeProfiles = profiles == null
                ? List.of()
                : profiles.stream()
                        .filter(Objects::nonNull)
                        .sorted(java.util.Comparator
                                .comparing(MavenProfileDefinition::sourceFile,
                                        java.util.Comparator.nullsFirst(String::compareTo))
                                .thenComparing(MavenProfileDefinition::profileId,
                                        java.util.Comparator.nullsFirst(String::compareTo)))
                        .toList();

        List<DiscoveryDiagnostic> diagnostics = new ArrayList<>();
        List<Candidate> rawCandidates = new ArrayList<>();

        // Always include a clean baseline context with no host properties.
        rawCandidates.add(new Candidate(
                baseContext(DEFAULT_JDK_VERSION, projectDirectory),
                "baseline-default"
        ));

        collectDimensionCandidates(
                safeProfiles,
                projectDirectory,
                rawCandidates,
                diagnostics
        );

        Map<String, GeneratedBuildContext> deduplicated =
                new LinkedHashMap<>();
        boolean truncated = false;

        for (Candidate candidate : rawCandidates) {
            GeneratedBuildContext evaluated = evaluateCandidate(
                    candidate,
                    safeProfiles,
                    diagnostics
            );
            if (evaluated == null) {
                continue;
            }

            String dedupKey = deduplicationKey(evaluated);
            if (deduplicated.containsKey(dedupKey)) {
                continue;
            }

            if (deduplicated.size() >= maxContexts) {
                truncated = true;
                diagnostics.add(new DiscoveryDiagnostic(
                        "project",
                        "WARNING",
                        "Build-context generation reached maxContexts limit ("
                                + maxContexts
                                + "). Additional candidate contexts were omitted."
                ));
                break;
            }

            String contextId = "ctx-" + (deduplicated.size() + 1);
            deduplicated.put(
                    dedupKey,
                    new GeneratedBuildContext(
                            contextId,
                            evaluated.context(),
                            evaluated.activeProfileIds(),
                            evaluated.inactiveProfileIds(),
                            evaluated.rationale()
                    )
            );
        }

        return new BuildContextGenerationResult(
                List.copyOf(deduplicated.values()),
                List.copyOf(diagnostics),
                maxContexts,
                truncated
        );
    }

    private void collectDimensionCandidates(
            List<MavenProfileDefinition> profiles,
            Path projectDirectory,
            List<Candidate> candidates,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        Set<String> seenJdks = new LinkedHashSet<>();
        Set<String> seenOsKeys = new LinkedHashSet<>();
        Set<String> seenProps = new LinkedHashSet<>();

        for (MavenProfileDefinition profile : profiles) {
            if (!profile.activationPresent()) {
                // Explicit-only profile (no <activation> section).
                candidates.add(new Candidate(
                        new MavenBuildContext(
                                DEFAULT_JDK_VERSION,
                                null,
                                null,
                                null,
                                null,
                                Map.of(),
                                Map.of(),
                                projectDirectory,
                                Set.of(profile.profileId()),
                                Set.of()
                        ),
                        "explicit-profile:" + profile.profileId()
                ));
                continue;
            }

            if (profile.activeByDefault() && !hasConditionalActivation(profile)) {
                candidates.add(new Candidate(
                        new MavenBuildContext(
                                DEFAULT_JDK_VERSION,
                                null,
                                null,
                                null,
                                null,
                                Map.of(),
                                Map.of(),
                                projectDirectory,
                                Set.of(),
                                Set.of(profile.profileId())
                        ),
                        "deactivate-default:" + profile.profileId()
                ));
            }

            // JDK dimension.
            if (profile.jdk() != null && !profile.jdk().isBlank()) {
                for (String jdkCandidate :
                        synthesizeJdkVersions(profile, diagnostics)) {
                    if (seenJdks.add(jdkCandidate)) {
                        candidates.add(new Candidate(
                                baseContext(jdkCandidate, projectDirectory),
                                "jdk:" + jdkCandidate
                        ));
                    }
                }
            }

            // OS dimension.
            if (hasOsCondition(profile)) {
                OsSpec osSpec = synthesizeOsSpec(profile, diagnostics);
                if (osSpec != null) {
                    String osKey = osSpec.name() + "|" + osSpec.family()
                            + "|" + osSpec.arch() + "|" + osSpec.version();
                    if (seenOsKeys.add(osKey)) {
                        candidates.add(new Candidate(
                                new MavenBuildContext(
                                        DEFAULT_JDK_VERSION,
                                        osSpec.name(),
                                        osSpec.family(),
                                        osSpec.arch(),
                                        osSpec.version(),
                                        Map.of(),
                                        Map.of(),
                                        projectDirectory,
                                        Set.of(),
                                        Set.of()
                                ),
                                "os:" + (osSpec.family() != null
                                        ? osSpec.family()
                                        : osSpec.name())
                        ));
                    }
                }
            }

            // Property dimension (represented as userProperties -Dkey=value).
            if (profile.propertyName() != null
                    && !profile.propertyName().isBlank()) {
                Map<String, String> propMap =
                        synthesizeProperty(profile);
                String propKey = propMap.toString();
                if (!propMap.isEmpty() && seenProps.add(propKey)) {
                    candidates.add(new Candidate(
                            new MavenBuildContext(
                                    DEFAULT_JDK_VERSION,
                                    null,
                                    null,
                                    null,
                                    null,
                                    Map.of(),
                                    propMap,
                                    projectDirectory,
                                    Set.of(),
                                    Set.of()
                            ),
                            "property:" + profile.propertyName()
                                    + (profile.propertyValue() != null
                                    ? "=" + profile.propertyValue()
                                    : "")
                    ));
                }
            }

            // File activation dimension.
            if (profile.fileExists() != null || profile.fileMissing() != null) {
                if (projectDirectory == null) {
                    diagnostics.add(new DiscoveryDiagnostic(
                            profile.sourceFile(),
                            "WARNING",
                            "File-based activation for profile '"
                                    + profile.profileId()
                                    + "' cannot be evaluated without a local projectDirectory."
                    ));
                } else {
                    String expr = profile.fileExists() != null
                            ? profile.fileExists()
                            : profile.fileMissing();
                    if (expr.contains("${")
                            && !expr.contains("${project.basedir}")) {
                        diagnostics.add(new DiscoveryDiagnostic(
                                profile.sourceFile(),
                                "WARNING",
                                "File-based activation expression '"
                                        + expr
                                        + "' for profile '"
                                        + profile.profileId()
                                        + "' contains unresolved placeholders."
                        ));
                    }
                }
            }
        }
    }

    private List<String> synthesizeJdkVersions(
            MavenProfileDefinition profile,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        String jdk = profile.jdk().trim();
        if (jdk.startsWith("!")) {
            String excluded = jdk.substring(1).trim();
            String alt = excluded.startsWith("21") ? "17" : "21";
            return List.of(alt);
        }
        if (!jdk.startsWith("[") && !jdk.startsWith("(")) {
            return List.of(jdk);
        }

        try {
            if (jdk.length() < 3) {
                throw new IllegalArgumentException("Range too short");
            }
            char first = jdk.charAt(0);
            String inner = jdk.substring(1, jdk.length() - 1);
            if (!inner.contains(",")) {
                return List.of(inner.trim());
            }
            String[] bounds = inner.split(",", -1);
            if (bounds.length != 2) {
                throw new IllegalArgumentException("Invalid range bounds");
            }
            String lower = bounds[0].trim();
            String upper = bounds[1].trim();
            if (!lower.isEmpty()) {
                if (first == '[') {
                    return List.of(lower);
                }
                return List.of(bumpMinorVersion(lower));
            }
            if (!upper.isEmpty()) {
                return List.of(decrementVersion(upper));
            }
        } catch (RuntimeException e) {
            diagnostics.add(new DiscoveryDiagnostic(
                    profile.sourceFile(),
                    "WARNING",
                    "Unsupported JDK activation range '" + jdk
                            + "' for profile '" + profile.profileId()
                            + "': " + e.getMessage()
            ));
        }
        return List.of();
    }

    private String bumpMinorVersion(String version) {
        try {
            int dot = version.indexOf('.');
            if (dot < 0) {
                return String.valueOf(Integer.parseInt(version) + 1);
            }
            int major = Integer.parseInt(version.substring(0, dot));
            return String.valueOf(major + 1);
        } catch (NumberFormatException e) {
            return version;
        }
    }

    private String decrementVersion(String version) {
        try {
            int dot = version.indexOf('.');
            int major = dot < 0
                    ? Integer.parseInt(version)
                    : Integer.parseInt(version.substring(0, dot));
            return String.valueOf(Math.max(8, major - 1));
        } catch (NumberFormatException e) {
            return "11";
        }
    }

    private OsSpec synthesizeOsSpec(
            MavenProfileDefinition profile,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        String family = profile.osFamily();
        String name = profile.osName();
        String arch = profile.osArch();
        String version = profile.osVersion();

        if (version != null && version.toLowerCase(Locale.ROOT).startsWith("regex:")
                || version != null && version.toLowerCase(Locale.ROOT).startsWith("!regex:")) {
            diagnostics.add(new DiscoveryDiagnostic(
                    profile.sourceFile(),
                    "WARNING",
                    "Regex OS version activation '" + version
                            + "' for profile '" + profile.profileId()
                            + "' cannot be synthesized automatically."
            ));
            version = null;
        }

        if (family != null) {
            family = family.startsWith("!")
                    ? contrastingFamily(family.substring(1))
                    : family;
        }
        if (name != null) {
            name = name.startsWith("!")
                    ? contrastingOsName(name.substring(1))
                    : name;
        } else if (family != null) {
            name = defaultOsNameForFamily(family);
        }
        if (arch != null && arch.startsWith("!")) {
            arch = "amd64".equalsIgnoreCase(arch.substring(1))
                    ? "aarch64"
                    : "amd64";
        }
        if (version != null && version.startsWith("!")) {
            version = version.substring(1) + ".0-alt";
        }

        return new OsSpec(name, family, arch, version);
    }

    private String contrastingFamily(String family) {
        return "unix".equalsIgnoreCase(family) ? "windows" : "unix";
    }

    private String contrastingOsName(String name) {
        return name.toLowerCase(Locale.ROOT).contains("win")
                ? "Linux"
                : "Windows 11";
    }

    private String defaultOsNameForFamily(String family) {
        return switch (family.toLowerCase(Locale.ROOT)) {
            case "unix" -> "Linux";
            case "windows" -> "Windows 11";
            case "mac" -> "Mac OS X";
            default -> null;
        };
    }

    private Map<String, String> synthesizeProperty(
            MavenProfileDefinition profile
    ) {
        String rawName = profile.propertyName().trim();
        String name = profile.propertyNameNegated()
                ? rawName.substring(1).trim()
                : rawName;

        if (name.isEmpty()) {
            return Map.of();
        }

        if (profile.propertyNameNegated()) {
            // Setting the negated property exercises the inactive branch.
            return Map.of(name, "true");
        }

        if (profile.propertyValue() == null) {
            return Map.of(name, "true");
        }

        if (profile.propertyValueNegated()) {
            String excluded = profile.propertyValue().substring(1);
            return Map.of(name, excluded + "-other");
        }

        return Map.of(name, profile.propertyValue());
    }

    private GeneratedBuildContext evaluateCandidate(
            Candidate candidate,
            List<MavenProfileDefinition> profiles,
            List<DiscoveryDiagnostic> diagnostics
    ) {
        try {
            Set<MavenProfileDefinition> active =
                    activationEvaluator.evaluate(profiles, candidate.context());

            Set<String> activeIds = new TreeSet<>();
            for (MavenProfileDefinition profile : active) {
                activeIds.add(profile.profileId());
            }

            Set<String> inactiveIds = new TreeSet<>();
            for (MavenProfileDefinition profile : profiles) {
                if (!activeIds.contains(profile.profileId())) {
                    inactiveIds.add(profile.profileId());
                }
            }

            return new GeneratedBuildContext(
                    null,
                    candidate.context(),
                    activeIds,
                    inactiveIds,
                    candidate.rationale()
            );
        } catch (IllegalArgumentException e) {
            diagnostics.add(new DiscoveryDiagnostic(
                    "project",
                    "WARNING",
                    "Skipped candidate context '" + candidate.rationale()
                            + "' due to unsupported activation condition: "
                            + e.getMessage()
            ));
            return null;
        }
    }

    private String deduplicationKey(GeneratedBuildContext generated) {
        MavenBuildContext ctx = generated.context();
        Map<String, String> sortedSys = new TreeMap<>(ctx.systemProperties());
        Map<String, String> sortedUser = new TreeMap<>(ctx.userProperties());
        return String.join(
                "|",
                Objects.toString(ctx.jdkVersion(), ""),
                Objects.toString(ctx.osFamily(), ""),
                Objects.toString(ctx.osName(), ""),
                Objects.toString(ctx.osArch(), ""),
                Objects.toString(ctx.osVersion(), ""),
                sortedSys.toString(),
                sortedUser.toString(),
                generated.activeProfileIds().toString(),
                generated.inactiveProfileIds().toString()
        );
    }

    private boolean hasConditionalActivation(MavenProfileDefinition profile) {
        return profile.jdk() != null
                || hasOsCondition(profile)
                || profile.propertyName() != null
                || profile.fileExists() != null
                || profile.fileMissing() != null;
    }

    private boolean hasOsCondition(MavenProfileDefinition profile) {
        return profile.osName() != null
                || profile.osFamily() != null
                || profile.osArch() != null
                || profile.osVersion() != null;
    }

    private MavenBuildContext baseContext(
            String jdkVersion,
            Path projectDirectory
    ) {
        return new MavenBuildContext(
                jdkVersion,
                null,
                null,
                null,
                null,
                Map.of(),
                Map.of(),
                projectDirectory,
                Set.of(),
                Set.of()
        );
    }

    private record Candidate(MavenBuildContext context, String rationale) {
    }

    private record OsSpec(
            String name,
            String family,
            String arch,
            String version
    ) {
    }
}
