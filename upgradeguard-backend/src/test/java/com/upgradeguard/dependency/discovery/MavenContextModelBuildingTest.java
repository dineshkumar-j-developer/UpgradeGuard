package com.upgradeguard.dependency.discovery;

import com.upgradeguard.dependency.gradle.GradleDependencyParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenContextModelBuildingTest {

    private final MavenEffectiveModelBuilder modelBuilder =
            new MavenEffectiveModelBuilder();

    @TempDir
    Path tempDir;

    @Test
    void shouldActivateOnlyMatchingJdkProfileAndIsolateFromHostJdk() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>jdk-context-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>jdk17</id>
                            <activation>
                                <jdk>17</jdk>
                            </activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>jdk17-only</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                        <profile>
                            <id>jdk21</id>
                            <activation>
                                <jdk>21</jdk>
                            </activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>jdk21-only</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        MavenBuildContext jdk17Context = new MavenBuildContext(
                "17.0.12",
                null,
                null,
                null,
                null,
                Map.of(),
                null,
                Set.of(),
                Set.of()
        );

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(pom, "pom.xml", jdk17Context);

        assertTrue(dependencies.stream().anyMatch(d -> d.artifactId().equals("jdk17-only")));
        assertFalse(dependencies.stream().anyMatch(d -> d.artifactId().equals("jdk21-only")));
    }

    @Test
    void shouldActivateOsFamilyProfileWithoutHostOsLeakage() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>os-context-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>linux-native</id>
                            <activation>
                                <os>
                                    <family>unix</family>
                                </os>
                            </activation>
                            <dependencies>
                                <dependency>
                                    <groupId>io.netty</groupId>
                                    <artifactId>netty-transport-native-epoll</artifactId>
                                    <version>4.1.100.Final</version>
                                </dependency>
                            </dependencies>
                        </profile>
                        <profile>
                            <id>windows-native</id>
                            <activation>
                                <os>
                                    <family>windows</family>
                                </os>
                            </activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>windows-only-helper</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        MavenBuildContext unixContext = new MavenBuildContext(
                "21.0.4",
                "Linux",
                "unix",
                "amd64",
                "6.8.0",
                Map.of(),
                null,
                Set.of(),
                Set.of()
        );

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(pom, "pom.xml", unixContext);

        assertTrue(dependencies.stream()
                .anyMatch(d -> d.artifactId().equals("netty-transport-native-epoll")));
        assertFalse(dependencies.stream()
                .anyMatch(d -> d.artifactId().equals("windows-only-helper")));
    }

    @Test
    void shouldApplyProfilePropertiesAndManagedDependenciesForPropertyContext() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>property-context-test</artifactId>
                    <version>1.0.0</version>

                    <properties>
                        <lib.version>1.0.0</lib.version>
                    </properties>

                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>core-lib</artifactId>
                                <version>${lib.version}</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>

                    <dependencies>
                        <dependency>
                            <groupId>com.example</groupId>
                            <artifactId>core-lib</artifactId>
                        </dependency>
                    </dependencies>

                    <profiles>
                        <profile>
                            <id>next-gen</id>
                            <activation>
                                <property>
                                    <name>targetEnv</name>
                                    <value>next</value>
                                </property>
                            </activation>
                            <properties>
                                <lib.version>2.5.0</lib.version>
                            </properties>
                        </profile>
                    </profiles>
                </project>
                """;

        MavenBuildContext nextContext = new MavenBuildContext(
                "21",
                null,
                null,
                null,
                null,
                Map.of("targetEnv", "next"),
                null,
                Set.of(),
                Set.of()
        );

        DependencyDiscoveryResult result =
                modelBuilder.buildWithDiagnostics(pom, "pom.xml", nextContext);

        DependencyDeclaration dep = result.dependencies().stream()
                .filter(d -> d.artifactId().equals("core-lib"))
                .findFirst()
                .orElseThrow();
        assertEquals("2.5.0", dep.version());

        ManagedDependency managed = result.managedDependencies().stream()
                .filter(m -> m.artifactId().equals("core-lib"))
                .findFirst()
                .orElseThrow();
        assertEquals("2.5.0", managed.version());
        assertEquals("LOCAL", managed.managementSource());
    }

    @Test
    void shouldRespectExplicitProfileActivationAndDeactivation() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>explicit-profile-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>default-profile</id>
                            <activation>
                                <activeByDefault>true</activeByDefault>
                            </activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>default-dep</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                        <profile>
                            <id>opt-in</id>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>opt-in-dep</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        MavenBuildContext context = new MavenBuildContext(
                "21",
                null,
                null,
                null,
                null,
                Map.of(),
                null,
                Set.of("opt-in"),
                Set.of("default-profile")
        );

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(pom, "pom.xml", context);

        assertTrue(dependencies.stream().anyMatch(d -> d.artifactId().equals("opt-in-dep")));
        assertFalse(dependencies.stream().anyMatch(d -> d.artifactId().equals("default-dep")));
    }

    @Test
    void shouldEvaluateFileActivationAgainstContextProjectDirectory() throws Exception {
        Files.writeString(tempDir.resolve("feature.flag"), "enabled");

        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>file-activation-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>flag-present</id>
                            <activation>
                                <file>
                                    <exists>feature.flag</exists>
                                </file>
                            </activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>flagged-dep</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        MavenBuildContext contextWithDir = new MavenBuildContext(
                "21",
                null,
                null,
                null,
                null,
                Map.of(),
                tempDir,
                Set.of(),
                Set.of()
        );

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(pom, "pom.xml", contextWithDir);

        assertTrue(dependencies.stream().anyMatch(d -> d.artifactId().equals("flagged-dep")));
    }

    @Test
    void shouldResolveMultiModuleWithContextThroughDependencyDiscoveryService() throws Exception {
        String rootPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>parent</artifactId>
                    <version>1.0.0</version>
                    <packaging>pom</packaging>
                    <modules>
                        <module>service-a</module>
                    </modules>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>org.slf4j</groupId>
                                <artifactId>slf4j-api</artifactId>
                                <version>2.0.16</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """;

        String modulePom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.example</groupId>
                        <artifactId>parent</artifactId>
                        <version>1.0.0</version>
                    </parent>
                    <artifactId>service-a</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>org.slf4j</groupId>
                            <artifactId>slf4j-api</artifactId>
                        </dependency>
                    </dependencies>
                    <profiles>
                        <profile>
                            <id>ci</id>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>ci-agent</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        DependencyDiscoveryService discoveryService = new DependencyDiscoveryService(
                null,
                new DependencyFileDetector(),
                modelBuilder,
                new GradleDependencyParser(),
                new MavenProfileDiscovery()
        );

        List<BuildFileContent> buildFiles = List.of(
                new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, rootPom),
                new BuildFileContent("pom.xml", "service-a/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, modulePom)
        );

        MavenBuildContext ciContext = new MavenBuildContext(
                "21",
                null,
                null,
                null,
                null,
                Map.of(),
                null,
                Set.of("ci"),
                Set.of()
        );

        DependencyDiscoveryResult result =
                discoveryService.parseDependencies(buildFiles, ciContext);

        assertTrue(result.diagnostics().isEmpty());
        assertTrue(result.dependencies().stream()
                .anyMatch(d -> d.artifactId().equals("slf4j-api")
                        && "2.0.16".equals(d.version())
                        && "service-a/pom.xml".equals(d.sourceFile())));
        assertTrue(result.dependencies().stream()
                .anyMatch(d -> d.artifactId().equals("ci-agent")
                        && "service-a/pom.xml".equals(d.sourceFile())));
        assertTrue(result.managedDependencies().stream()
                .anyMatch(m -> m.artifactId().equals("slf4j-api")
                        && "PARENT_POM".equals(m.managementSource())
                        && "service-a/pom.xml".equals(m.sourceFile())));
    }

    @Test
    void shouldUseUserPropertiesAndIsolateFromHostSystemProperties() throws Exception {
        System.setProperty("upgradeguard.host.leak.test", "leaked-from-host");
        try {
            String pom = """
                    <project xmlns="http://maven.apache.org/POM/4.0.0">
                        <modelVersion>4.0.0</modelVersion>
                        <groupId>com.example</groupId>
                        <artifactId>user-props-test</artifactId>
                        <version>1.0.0</version>

                        <properties>
                            <lib.version>1.0.0</lib.version>
                            <host.prop>${upgradeguard.host.leak.test}</host.prop>
                        </properties>

                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>demo-lib</artifactId>
                                <version>${lib.version}</version>
                            </dependency>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>host-check</artifactId>
                                <version>${host.prop}</version>
                            </dependency>
                        </dependencies>

                        <profiles>
                            <profile>
                                <id>not-skipped</id>
                                <activation>
                                    <property>
                                        <name>!skipExtra</name>
                                    </property>
                                </activation>
                                <dependencies>
                                    <dependency>
                                        <groupId>com.example</groupId>
                                        <artifactId>extra-lib</artifactId>
                                        <version>1.0.0</version>
                                    </dependency>
                                </dependencies>
                            </profile>
                        </profiles>
                    </project>
                    """;

            MavenBuildContext context = new MavenBuildContext(
                    "21",
                    null,
                    null,
                    null,
                    null,
                    Map.of("lib.version", "1.5.0"),
                    Map.of("lib.version", "2.0.0"),
                    null,
                    Set.of(),
                    Set.of()
            );

            List<DependencyDeclaration> dependencies =
                    modelBuilder.build(pom, "pom.xml", context);

            DependencyDeclaration demoLib = dependencies.stream()
                    .filter(d -> d.artifactId().equals("demo-lib"))
                    .findFirst()
                    .orElseThrow();
            assertEquals("2.0.0", demoLib.version());

            DependencyDeclaration hostCheck = dependencies.stream()
                    .filter(d -> d.artifactId().equals("host-check"))
                    .findFirst()
                    .orElseThrow();
            assertEquals("${upgradeguard.host.leak.test}", hostCheck.version());

            assertTrue(dependencies.stream()
                    .anyMatch(d -> d.artifactId().equals("extra-lib")));
        } finally {
            System.clearProperty("upgradeguard.host.leak.test");
        }
    }

    @Test
    void shouldDeactivateDefaultProfileWhenAnotherProfileActivates() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>default-interaction-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>fallback-default</id>
                            <activation>
                                <activeByDefault>true</activeByDefault>
                            </activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>default-only</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                        <profile>
                            <id>jdk-21</id>
                            <activation>
                                <jdk>21</jdk>
                            </activation>
                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>jdk21-dep</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        MavenBuildContext jdk21Context = new MavenBuildContext(
                "21.0.5",
                null,
                null,
                null,
                null,
                Map.of(),
                null,
                Set.of(),
                Set.of()
        );

        List<DependencyDeclaration> deps =
                modelBuilder.build(pom, "pom.xml", jdk21Context);

        assertTrue(deps.stream().anyMatch(d -> d.artifactId().equals("jdk21-dep")));
        assertFalse(deps.stream().anyMatch(d -> d.artifactId().equals("default-only")));
    }

    @Test
    void shouldEmitDiagnosticsForInvalidPomAndIncompleteActivation() throws Exception {
        String invalidPom = "<project><broken></project>";
        String unresolvedFileActivationPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>unresolved-file-activation</artifactId>
                    <version>1.0.0</version>
                    <profiles>
                        <profile>
                            <id>broken-file</id>
                            <activation>
                                <file>
                                    <exists>${unknown.dir}/marker.txt</exists>
                                </file>
                            </activation>
                        </profile>
                    </profiles>
                </project>
                """;

        MavenBuildContext context = new MavenBuildContext(
                "21",
                null,
                null,
                null,
                null,
                Map.of(),
                tempDir,
                Set.of(),
                Set.of()
        );

        DependencyDiscoveryResult result = modelBuilder.buildWithDiagnostics(
                List.of(
                        new BuildFileContent("pom.xml", "bad/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, invalidPom),
                        new BuildFileContent("pom.xml", "warn/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, unresolvedFileActivationPom)
                ),
                context
        );

        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> "bad/pom.xml".equals(d.sourceFile()) && "ERROR".equals(d.severity())));
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> "warn/pom.xml".equals(d.sourceFile()) && "WARNING".equals(d.severity())));
    }
}
