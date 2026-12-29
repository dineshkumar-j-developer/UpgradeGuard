package com.upgradeguard.dependency.discovery;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenBuildContextGeneratorTest {

    private final MavenBuildContextGenerator generator =
            new MavenBuildContextGenerator();

    @Test
    void shouldGenerateDeduplicatedContextsAcrossProfileDimensions() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>multi-profile</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>jdk17-profile</id>
                            <activation>
                                <jdk>17</jdk>
                            </activation>
                        </profile>
                        <profile>
                            <id>linux-profile</id>
                            <activation>
                                <os>
                                    <family>unix</family>
                                </os>
                            </activation>
                        </profile>
                        <profile>
                            <id>prod-profile</id>
                            <activation>
                                <property>
                                    <name>env</name>
                                    <value>prod</value>
                                </property>
                            </activation>
                        </profile>
                        <profile>
                            <id>explicit-ci</id>
                        </profile>
                        <profile>
                            <id>default-fallback</id>
                            <activation>
                                <activeByDefault>true</activeByDefault>
                            </activation>
                        </profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                new MavenProfileDiscovery().discover(pom, "pom.xml");

        BuildContextGenerationResult result = generator.generate(profiles);

        assertFalse(result.truncated());
        assertTrue(result.contexts().stream()
                .anyMatch(c -> c.activeProfileIds().contains("default-fallback")));
        assertTrue(result.contexts().stream()
                .anyMatch(c -> c.activeProfileIds().contains("jdk17-profile")
                        && "17".equals(c.context().jdkVersion())));
        assertTrue(result.contexts().stream()
                .anyMatch(c -> c.activeProfileIds().contains("linux-profile")
                        && "unix".equals(c.context().osFamily())));
        assertTrue(result.contexts().stream()
                .anyMatch(c -> c.activeProfileIds().contains("prod-profile")
                        && "prod".equals(c.context().userProperties().get("env"))));
        assertTrue(result.contexts().stream()
                .anyMatch(c -> c.activeProfileIds().contains("explicit-ci")));
        assertTrue(result.contexts().stream()
                .anyMatch(c -> c.inactiveProfileIds().contains("default-fallback")));
    }

    @Test
    void shouldEnforceMaxContextsLimitAndReportTruncation() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>many-profiles</artifactId>
                    <version>1.0.0</version>
                    <profiles>
                        <profile><id>p1</id></profile>
                        <profile><id>p2</id></profile>
                        <profile><id>p3</id></profile>
                        <profile><id>p4</id></profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                new MavenProfileDiscovery().discover(pom, "pom.xml");

        BuildContextGenerationResult result = generator.generate(profiles, null, 2);

        assertTrue(result.truncated());
        assertEquals(2, result.contexts().size());
        assertEquals(2, result.maxContextsLimit());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> "WARNING".equals(d.severity())
                        && d.message().contains("maxContexts")));
    }

    @Test
    void shouldReportWarningForFileActivationWithoutProjectDirectoryAndRegexOsVersion() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>unsupported-activation</artifactId>
                    <version>1.0.0</version>
                    <profiles>
                        <profile>
                            <id>file-prof</id>
                            <activation>
                                <file>
                                    <exists>marker.txt</exists>
                                </file>
                            </activation>
                        </profile>
                        <profile>
                            <id>regex-os</id>
                            <activation>
                                <os>
                                    <version>regex:6\\..*</version>
                                </os>
                            </activation>
                        </profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                new MavenProfileDiscovery().discover(pom, "pom.xml");

        BuildContextGenerationResult result = generator.generate(profiles, null, 16);

        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.message().contains("file-prof")
                        && d.message().contains("projectDirectory")));
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.message().contains("regex-os")
                        && d.message().contains("Regex OS version")));
    }

    @Test
    void shouldGenerateDeterministicOrderRegardlessOfInputProfileOrder() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>order-test</artifactId>
                    <version>1.0.0</version>
                    <profiles>
                        <profile><id>zeta</id></profile>
                        <profile><id>alpha</id><activation><jdk>17</jdk></activation></profile>
                        <profile><id>beta</id><activation><os><family>unix</family></os></activation></profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> forward =
                new MavenProfileDiscovery().discover(pom, "pom.xml");
        List<MavenProfileDefinition> reversed = List.of(
                forward.get(2),
                forward.get(1),
                forward.get(0)
        );

        BuildContextGenerationResult resA = generator.generate(forward);
        BuildContextGenerationResult resB = generator.generate(reversed);

        assertEquals(resA.contexts(), resB.contexts());
    }

    @Test
    void shouldHandleEmptyAndNullInputsAndRejectInvalidMaxContexts() {
        BuildContextGenerationResult empty = generator.generate(List.of());
        assertEquals(1, empty.contexts().size());
        assertFalse(empty.truncated());
        assertEquals("ctx-1", empty.contexts().get(0).contextId());

        BuildContextGenerationResult nullInput = generator.generate(null);
        assertEquals(1, nullInput.contexts().size());

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> generator.generate(List.of(), null, 0)
        );
    }
}
