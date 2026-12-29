
package com.upgradeguard.dependency.discovery;

import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class MavenProfileActivationEvaluator {

    public Set<MavenProfileDefinition> evaluate(
            List<MavenProfileDefinition> profiles,
            MavenBuildContext context
    ) {

        Set<MavenProfileDefinition> activeProfiles =
                new LinkedHashSet<>();

        Map<String, List<MavenProfileDefinition>> profilesByPom =
                profiles.stream().collect(
                        Collectors.groupingBy(
                                MavenProfileDefinition::sourceFile,
                                LinkedHashMap::new,
                                Collectors.toList()
                        )
                );

        for (List<MavenProfileDefinition> pomProfiles :
                profilesByPom.values()) {

            List<MavenProfileDefinition> defaultProfiles =
                    new ArrayList<>();

            boolean anotherProfileActive = false;

            for (MavenProfileDefinition profile : pomProfiles) {

                if (context.explicitlyInactiveProfiles()
                        .contains(profile.profileId())) {
                    continue;
                }

                if (context.explicitlyActiveProfiles()
                        .contains(profile.profileId())) {

                    activeProfiles.add(profile);
                    anotherProfileActive = true;
                    continue;
                }

                if (!profile.activationPresent()) {
                    continue;
                }

                if (profile.activeByDefault()) {
                    defaultProfiles.add(profile);
                }

                if (matchesActivation(profile, context)) {
                    activeProfiles.add(profile);
                    anotherProfileActive = true;
                }
            }

            if (!anotherProfileActive) {
                for (MavenProfileDefinition profile : defaultProfiles) {

                    if (!context.explicitlyInactiveProfiles()
                            .contains(profile.profileId())) {

                        activeProfiles.add(profile);
                    }
                }
            }
        }

        return Set.copyOf(activeProfiles);
    }

    private boolean matchesActivation(
            MavenProfileDefinition profile,
            MavenBuildContext context
    ) {

        boolean hasCondition =
                profile.jdk() != null
                        || profile.osName() != null
                        || profile.osFamily() != null
                        || profile.osArch() != null
                        || profile.osVersion() != null
                        || profile.propertyName() != null
                        || profile.fileExists() != null
                        || profile.fileMissing() != null;

        if (!hasCondition) {
            return false;
        }

        return matchesJdk(profile.jdk(), context.jdkVersion())
                && matchesOs(profile, context)
                && matchesProperty(profile, context)
                && matchesFiles(profile, context);
    }

    private boolean matchesJdk(
            String expected,
            String actual
    ) {

        if (expected == null) {
            return true;
        }

        if (actual == null || actual.isBlank()) {
            return false;
        }

        if (expected.startsWith("!")) {
            return !actual.startsWith(expected.substring(1));
        }

        if (!expected.startsWith("[")
                && !expected.startsWith("(")) {

            return actual.startsWith(expected);
        }

        return matchesJdkRange(expected, actual);
    }

    private boolean matchesJdkRange(
            String range,
            String actual
    ) {

        try {
            if (range.length() < 3) {
                throw new IllegalArgumentException(
                        "Invalid JDK version range: " + range
                );
            }

            char first = range.charAt(0);
            char last = range.charAt(range.length() - 1);

            String contents = range.substring(1, range.length() - 1);

            if (!contents.contains(",")) {

                if (first != '[' || last != ']') {
                    throw new IllegalArgumentException(
                            "Invalid exact JDK version range: " + range
                    );
                }

                return new DefaultArtifactVersion(actual)
                        .compareTo(
                                new DefaultArtifactVersion(contents.trim())
                        ) == 0;
            }

            String[] bounds = contents.split(",", -1);

            if (bounds.length != 2) {
                throw new IllegalArgumentException(
                        "Invalid JDK version range: " + range
                );
            }

            String lower = bounds[0].trim();
            String upper = bounds[1].trim();

            DefaultArtifactVersion actualVersion =
                    new DefaultArtifactVersion(actual);

            if (!lower.isEmpty()) {

                int comparison = actualVersion.compareTo(
                        new DefaultArtifactVersion(lower)
                );

                if (comparison < 0
                        || (comparison == 0 && first == '(')) {
                    return false;
                }
            }

            if (!upper.isEmpty()) {

                int comparison = actualVersion.compareTo(
                        new DefaultArtifactVersion(upper)
                );

                if (comparison > 0
                        || (comparison == 0 && last == ')')) {
                    return false;
                }
            }

            return true;

        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "Unable to evaluate JDK version range: " + range,
                    e
            );
        }
    }

    private boolean matchesOs(
            MavenProfileDefinition profile,
            MavenBuildContext context
    ) {

        return matchesOsValue(profile.osName(), context.osName(), false)
                && matchesOsValue(
                profile.osFamily(),
                context.osFamily(),
                false
        )
                && matchesOsValue(
                profile.osArch(),
                context.osArch(),
                false
        )
                && matchesOsValue(
                profile.osVersion(),
                context.osVersion(),
                true
        );
    }

    private boolean matchesOsValue(
            String expected,
            String actual,
            boolean allowRegex
    ) {

        if (expected == null) {
            return true;
        }

        if (actual == null) {
            return false;
        }

        boolean negated = expected.startsWith("!");

        String value = negated
                ? expected.substring(1)
                : expected;

        boolean matches;

        if (allowRegex && value.startsWith("regex:")) {

            matches = Pattern.compile(
                    value.substring(6),
                    Pattern.CASE_INSENSITIVE
            ).matcher(actual).matches();

        } else {

            matches = value.equalsIgnoreCase(actual);
        }

        return negated != matches;
    }

    private boolean matchesProperty(
            MavenProfileDefinition profile,
            MavenBuildContext context
    ) {

        if (profile.propertyName() == null) {
            return true;
        }

        String propertyName = profile.propertyNameNegated()
                ? profile.propertyName().substring(1)
                : profile.propertyName();

        String actualValue = context.userProperties().containsKey(propertyName)
                ? context.userProperties().get(propertyName)
                : context.systemProperties().get(propertyName);

        if (profile.propertyNameNegated()) {
            return actualValue == null;
        }

        if (actualValue == null) {
            return profile.propertyValueNegated();
        }

        if (profile.propertyValue() == null) {
            return true;
        }

        String expectedValue = profile.propertyValueNegated()
                ? profile.propertyValue().substring(1)
                : profile.propertyValue();

        boolean matches = actualValue.equals(expectedValue);

        return profile.propertyValueNegated()
                ? !matches
                : matches;
    }

    private boolean matchesFiles(
            MavenProfileDefinition profile,
            MavenBuildContext context
    ) {

        if (profile.fileExists() == null
                && profile.fileMissing() == null) {
            return true;
        }

        if (context.projectDirectory() == null) {
            return false;
        }

        if (profile.fileExists() != null) {

            Path existsPath = resolveFilePath(
                    profile.fileExists(),
                    context
            );

            if (!Files.exists(existsPath)) {
                return false;
            }
        }

        if (profile.fileMissing() != null) {

            Path missingPath = resolveFilePath(
                    profile.fileMissing(),
                    context
            );

            if (Files.exists(missingPath)) {
                return false;
            }
        }

        return true;
    }

    private Path resolveFilePath(
            String expression,
            MavenBuildContext context
    ) {

        String resolved = expression.replace(
                "${project.basedir}",
                context.projectDirectory().toString()
        );

        for (Map.Entry<String, String> entry :
                context.userProperties().entrySet()) {

            resolved = resolved.replace(
                    "${" + entry.getKey() + "}",
                    entry.getValue()
            );
        }

        for (Map.Entry<String, String> entry :
                context.systemProperties().entrySet()) {

            resolved = resolved.replace(
                    "${" + entry.getKey() + "}",
                    entry.getValue()
            );
        }

        if (resolved.contains("${")) {
            throw new IllegalArgumentException(
                    "Unsupported or unresolved file activation expression: "
                            + resolved
            );
        }

        Path path = Path.of(resolved);

        if (!path.isAbsolute()) {
            path = context.projectDirectory().resolve(path);
        }

        return path.normalize();
    }
}
