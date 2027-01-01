package com.upgradeguard.upgrade.service;

import org.eclipse.aether.util.version.GenericVersionScheme;
import org.eclipse.aether.version.InvalidVersionSpecificationException;
import org.eclipse.aether.version.Version;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic Maven version ordering and semantic update classification backed by
 * Maven Resolver's {@link GenericVersionScheme}.
 */
public final class MavenVersionComparator {

    private static final GenericVersionScheme VERSION_SCHEME = new GenericVersionScheme();
    private static final Pattern NUMERIC_VERSION = Pattern.compile("^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:[.-].*)?$");
    private static final Pattern UNSTABLE_QUALIFIER = Pattern.compile(
            "(?i)(^|[.\\-_])(snapshot|alpha|beta|milestone|rc|cr|ea|dev|pr|preview|m\\d+|a\\d+|b\\d+)([.\\-_\\d]|$)"
    );

    private MavenVersionComparator() {
    }

    public static boolean isConcreteVersion(String version) {
        if (version == null || version.isBlank()) {
            return false;
        }
        String trimmed = version.trim();
        return !trimmed.contains("${")
                && !trimmed.contains("[")
                && !trimmed.contains("]")
                && !trimmed.contains("(")
                && !trimmed.contains(")")
                && !trimmed.contains(",");
    }

    public static boolean isStableRelease(String version) {
        if (!isConcreteVersion(version)) {
            return false;
        }
        String lower = version.trim().toLowerCase(Locale.ROOT);
        if (UNSTABLE_QUALIFIER.matcher(lower).find()) {
            return false;
        }
        return parseNumericParts(version.trim()).isPresent();
    }

    public static Optional<String> findHighestNewerStableVersion(String currentVersion, List<String> availableVersions) {
        if (!isConcreteVersion(currentVersion) || availableVersions == null || availableVersions.isEmpty()) {
            return Optional.empty();
        }
        Version current;
        try {
            current = VERSION_SCHEME.parseVersion(currentVersion.trim());
        } catch (InvalidVersionSpecificationException e) {
            return Optional.empty();
        }

        Version bestParsed = null;
        String bestRaw = null;

        for (String raw : availableVersions) {
            if (!isStableRelease(raw)) {
                continue;
            }
            String candidate = raw.trim();
            try {
                Version parsed = VERSION_SCHEME.parseVersion(candidate);
                if (parsed.compareTo(current) > 0) {
                    if (bestParsed == null
                            || parsed.compareTo(bestParsed) > 0
                            || (parsed.compareTo(bestParsed) == 0 && candidate.compareTo(bestRaw) > 0)) {
                        bestParsed = parsed;
                        bestRaw = candidate;
                    }
                }
            } catch (InvalidVersionSpecificationException ignored) {
                // Ignore malformed version entries in metadata.
            }
        }

        return Optional.ofNullable(bestRaw);
    }

    public static String classifyUpdateType(String currentVersion, String candidateVersion) {
        Optional<int[]> currentParts = parseNumericParts(currentVersion);
        Optional<int[]> candidateParts = parseNumericParts(candidateVersion);
        if (currentParts.isEmpty() || candidateParts.isEmpty()) {
            return "MINOR";
        }
        int[] cur = currentParts.get();
        int[] cand = candidateParts.get();
        if (cand[0] != cur[0]) {
            return "MAJOR";
        }
        if (cand[1] != cur[1]) {
            return "MINOR";
        }
        return "PATCH";
    }

    private static Optional<int[]> parseNumericParts(String version) {
        if (version == null || version.isBlank()) {
            return Optional.empty();
        }
        Matcher matcher = NUMERIC_VERSION.matcher(version.trim());
        if (!matcher.matches()) {
            return Optional.empty();
        }
        try {
            int major = Integer.parseInt(matcher.group(1));
            int minor = matcher.group(2) == null ? 0 : Integer.parseInt(matcher.group(2));
            int patch = matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3));
            return Optional.of(new int[]{major, minor, patch});
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
