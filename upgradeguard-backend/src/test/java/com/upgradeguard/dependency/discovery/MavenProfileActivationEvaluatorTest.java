
package com.upgradeguard.dependency.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MavenProfileActivationEvaluatorTest {

    private final MavenProfileActivationEvaluator evaluator =
            new MavenProfileActivationEvaluator();

    @TempDir
    Path tempDirectory;

    private MavenBuildContext context(
            String jdk,
            String osName,
            String osFamily,
            String osArch,
            String osVersion,
            Map<String, String> properties,
            Set<String> active,
            Set<String> inactive
    ) {
        return new MavenBuildContext(
                jdk,
                osName,
                osFamily,
                osArch,
                osVersion,
                properties,
                tempDirectory,
                active,
                inactive
        );
    }

    private MavenProfileDefinition profile(
            String id,
            boolean activationPresent,
            boolean activeByDefault,
            String jdk,
            String osName,
            String osFamily,
            String osArch,
            String osVersion,
            String propertyName,
            String propertyValue,
            boolean propertyNameNegated,
            boolean propertyValueNegated,
            String fileExists,
            String fileMissing
    ) {
        return new MavenProfileDefinition(
                "pom.xml",
                id,
                activationPresent,
                activeByDefault,
                jdk,
                osName,
                osFamily,
                osArch,
                osVersion,
                propertyName,
                propertyValue,
                propertyNameNegated,
                propertyValueNegated,
                fileExists,
                fileMissing
        );
    }

    private boolean isActive(
            MavenProfileDefinition profile,
            MavenBuildContext context
    ) {
        return evaluator.evaluate(
                List.of(profile),
                context
        ).contains(profile);
    }

    @Test
    void shouldActivateProfileForMatchingJdkPrefix() {

        MavenProfileDefinition profile = profile(
                "java-21", true, false,
                "21", null, null, null, null,
                null, null, false, false,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21.0.8", null, null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldNotActivateProfileForNegatedJdkPrefix() {

        MavenProfileDefinition profile = profile(
                "not-java-17", true, false,
                "!17", null, null, null, null,
                null, null, false, false,
                null, null
        );

        assertFalse(isActive(
                profile,
                context("17.0.9", null, null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateProfileForMatchingJdkRange() {

        MavenProfileDefinition profile = profile(
                "supported-java", true, false,
                "[17,22)", null, null, null, null,
                null, null, false, false,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldNotActivateProfileOutsideJdkRange() {

        MavenProfileDefinition profile = profile(
                "supported-java", true, false,
                "[17,22)", null, null, null, null,
                null, null, false, false,
                null, null
        );

        assertFalse(isActive(
                profile,
                context("23", null, null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateProfileForMatchingOsName() {

        MavenProfileDefinition profile = profile(
                "windows-profile", true, false,
                null, "Windows 11", null, null, null,
                null, null, false, false,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21", "Windows 11", null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldNotActivateProfileForNegatedOsName() {

        MavenProfileDefinition profile = profile(
                "non-windows", true, false,
                null, "!Windows", null, null, null,
                null, null, false, false,
                null, null
        );

        assertFalse(isActive(
                profile,
                context("21", "Windows", null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateProfileWhenPropertyExists() {

        MavenProfileDefinition profile = profile(
                "debug-profile", true, false,
                null, null, null, null, null,
                "debug", null, false, false,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of("debug", "true"),
                        Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateProfileWhenNegatedPropertyIsMissing() {

        MavenProfileDefinition profile = profile(
                "no-debug-profile", true, false,
                null, null, null, null, null,
                "!debug", null, true, false,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateProfileForMatchingPropertyValue() {

        MavenProfileDefinition profile = profile(
                "debug-enabled", true, false,
                null, null, null, null, null,
                "debug", "true", false, false,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of("debug", "true"),
                        Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateProfileForNegatedPropertyValue() {

        MavenProfileDefinition profile = profile(
                "debug-disabled", true, false,
                null, null, null, null, null,
                "debug", "!true", false, true,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of("debug", "false"),
                        Set.of(), Set.of())
        ));
    }

    @Test
    void shouldNotActivateProfileWhenNegatedPropertyValueMatches() {

        MavenProfileDefinition profile = profile(
                "debug-disabled", true, false,
                null, null, null, null, null,
                "debug", "!true", false, true,
                null, null
        );

        assertFalse(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of("debug", "true"),
                        Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateProfileWhenFileExists() throws Exception {

        Files.createFile(tempDirectory.resolve("config.properties"));

        MavenProfileDefinition profile = profile(
                "file-exists", true, false,
                null, null, null, null, null,
                null, null, false, false,
                "config.properties", null
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateProfileWhenFileIsMissing() {

        MavenProfileDefinition profile = profile(
                "file-missing", true, false,
                null, null, null, null, null,
                null, null, false, false,
                null, "missing.properties"
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldActivateExplicitlyActivatedProfile() {

        MavenProfileDefinition profile = profile(
                "production", false, false,
                null, null, null, null, null,
                null, null, false, false,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of(), Set.of("production"), Set.of())
        ));
    }

    @Test
    void shouldNotActivateExplicitlyDeactivatedProfile() {

        MavenProfileDefinition profile = profile(
                "production", true, false,
                "21", null, null, null, null,
                null, null, false, false,
                null, null
        );

        assertFalse(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of(),
                        Set.of(),
                        Set.of("production"))
        ));
    }

    @Test
    void shouldActivateDefaultProfileWhenNoOtherProfileIsActive() {

        MavenProfileDefinition profile = profile(
                "default-profile", true, true,
                null, null, null, null, null,
                null, null, false, false,
                null, null
        );

        assertTrue(isActive(
                profile,
                context("21", null, null, null, null,
                        Map.of(), Set.of(), Set.of())
        ));
    }

    @Test
    void shouldSuppressDefaultProfileWhenAnotherProfileActivates() {

        MavenProfileDefinition defaultProfile = profile(
                "default-profile", true, true,
                null, null, null, null, null,
                null, null, false, false,
                null, null
        );

        MavenProfileDefinition anotherProfile = profile(
                "debug-profile", true, false,
                null, null, null, null, null,
                "debug", null, false, false,
                null, null
        );

        Set<MavenProfileDefinition> activeProfiles =
                evaluator.evaluate(
                        List.of(defaultProfile, anotherProfile),
                        context("21", null, null, null, null,
                                Map.of("debug", "true"),
                                Set.of(), Set.of())
                );

        assertTrue(activeProfiles.contains(anotherProfile));
        assertFalse(activeProfiles.contains(defaultProfile));
    }

    @Test
    void shouldKeepDefaultProfilesIndependentAcrossDifferentPoms() {

        MavenProfileDefinition defaultProfileA =
                new MavenProfileDefinition(
                        "module-a/pom.xml",
                        "default-a",
                        true, true,
                        null, null, null, null, null,
                        null, null, false, false,
                        null, null
                );

        MavenProfileDefinition activeProfileA =
                new MavenProfileDefinition(
                        "module-a/pom.xml",
                        "debug-a",
                        true, false,
                        null, null, null, null, null,
                        "debug", null, false, false,
                        null, null
                );

        MavenProfileDefinition defaultProfileB =
                new MavenProfileDefinition(
                        "module-b/pom.xml",
                        "default-b",
                        true, true,
                        null, null, null, null, null,
                        null, null, false, false,
                        null, null
                );

        Set<MavenProfileDefinition> activeProfiles =
                evaluator.evaluate(
                        List.of(
                                defaultProfileA,
                                activeProfileA,
                                defaultProfileB
                        ),
                        context("21", null, null, null, null,
                                Map.of("debug", "true"),
                                Set.of(), Set.of())
                );

        assertTrue(activeProfiles.contains(activeProfileA));
        assertFalse(activeProfiles.contains(defaultProfileA));
        assertTrue(activeProfiles.contains(defaultProfileB));
    }

    @Test
    void shouldGiveUserPropertiesPrecedenceOverSystemPropertiesAndSupportMultipleActiveProfiles() {
        MavenProfileDefinition prodProfile = profile(
                "prod", true, false,
                null, null, null, null, null,
                "env", "prod", false, false,
                null, null
        );
        MavenProfileDefinition jdk21Profile = profile(
                "jdk21", true, false,
                "21", null, null, null, null,
                null, null, false, false,
                null, null
        );
        MavenProfileDefinition extraExplicit = profile(
                "extra", false, false,
                null, null, null, null, null,
                null, null, false, false,
                null, null
        );

        MavenBuildContext context = new MavenBuildContext(
                "21.0.5",
                null,
                null,
                null,
                null,
                Map.of("env", "dev"),
                Map.of("env", "prod"),
                tempDirectory,
                Set.of("extra"),
                Set.of()
        );

        Set<MavenProfileDefinition> active = evaluator.evaluate(
                List.of(prodProfile, jdk21Profile, extraExplicit),
                context
        );

        assertEquals(3, active.size());
        assertTrue(active.contains(prodProfile));
        assertTrue(active.contains(jdk21Profile));
        assertTrue(active.contains(extraExplicit));
    }

    @Test
    void shouldThrowClearErrorForUnresolvedFileActivationExpression() {
        MavenProfileDefinition profile = profile(
                "bad-file", true, false,
                null, null, null, null, null,
                null, null, false, false,
                "${missing.prop}/marker.txt", null
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> evaluator.evaluate(
                        List.of(profile),
                        context("21", null, null, null, null, Map.of(), Set.of(), Set.of())
                )
        );
        assertTrue(ex.getMessage().contains("${missing.prop}"));
    }

    @Test
    void shouldKeepParentAndChildDefaultProfilesIndependent() {
        MavenProfileDefinition parentDefault = new MavenProfileDefinition(
                "pom.xml",
                "parent-default",
                true, true,
                null, null, null, null, null,
                null, null, false, false,
                null, null
        );
        MavenProfileDefinition childActive = new MavenProfileDefinition(
                "module-a/pom.xml",
                "child-active",
                true, false,
                "21", null, null, null, null,
                null, null, false, false,
                null, null
        );
        MavenProfileDefinition childDefault = new MavenProfileDefinition(
                "module-a/pom.xml",
                "child-default",
                true, true,
                null, null, null, null, null,
                null, null, false, false,
                null, null
        );

        Set<MavenProfileDefinition> active = evaluator.evaluate(
                List.of(parentDefault, childActive, childDefault),
                context("21", null, null, null, null, Map.of(), Set.of(), Set.of())
        );

        assertTrue(active.contains(parentDefault));
        assertTrue(active.contains(childActive));
        assertFalse(active.contains(childDefault));
    }
}
