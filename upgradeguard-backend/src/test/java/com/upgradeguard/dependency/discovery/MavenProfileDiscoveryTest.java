
package com.upgradeguard.dependency.discovery;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MavenProfileDiscoveryTest {

    private final MavenProfileDiscovery discovery =
            new MavenProfileDiscovery();

    @Test
    void shouldDiscoverProfileWithoutActivation() throws Exception {

        String pom = """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>profile-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>development</id>
                        </profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                discovery.discover(pom, "pom.xml");

        assertEquals(1, profiles.size());

        MavenProfileDefinition profile = profiles.get(0);

        assertEquals("development", profile.profileId());
        assertEquals("pom.xml", profile.sourceFile());
        assertFalse(profile.activationPresent());
        assertFalse(profile.activeByDefault());
    }

    @Test
    void shouldDiscoverJdkActivation() throws Exception {

        String pom = """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>profile-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>java-21</id>
                            <activation>
                                <jdk>[21,22)</jdk>
                            </activation>
                        </profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                discovery.discover(pom, "pom.xml");

        assertEquals(1, profiles.size());

        MavenProfileDefinition profile = profiles.get(0);

        assertTrue(profile.activationPresent());
        assertEquals("[21,22)", profile.jdk());
    }

    @Test
    void shouldDiscoverOsActivation() throws Exception {

        String pom = """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>profile-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>windows-build</id>
                            <activation>
                                <os>
                                    <name>Windows 11</name>
                                    <family>windows</family>
                                    <arch>amd64</arch>
                                    <version>10.0</version>
                                </os>
                            </activation>
                        </profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                discovery.discover(pom, "pom.xml");

        MavenProfileDefinition profile = profiles.get(0);

        assertEquals("Windows 11", profile.osName());
        assertEquals("windows", profile.osFamily());
        assertEquals("amd64", profile.osArch());
        assertEquals("10.0", profile.osVersion());
    }

    @Test
    void shouldDiscoverPropertyActivation() throws Exception {

        String pom = """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>profile-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>production</id>
                            <activation>
                                <property>
                                    <name>environment</name>
                                    <value>production</value>
                                </property>
                            </activation>
                        </profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                discovery.discover(pom, "pom.xml");

        MavenProfileDefinition profile = profiles.get(0);

        assertEquals("environment", profile.propertyName());
        assertEquals("production", profile.propertyValue());
    }

    @Test
    void shouldDiscoverFileActivation() throws Exception {

        String pom = """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>profile-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>special-build</id>
                            <activation>
                                <file>
                                    <exists>src/special/config.xml</exists>
                                    <missing>src/special/disabled.xml</missing>
                                </file>
                            </activation>
                        </profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                discovery.discover(pom, "pom.xml");

        MavenProfileDefinition profile = profiles.get(0);

        assertEquals(
                "src/special/config.xml",
                profile.fileExists()
        );

        assertEquals(
                "src/special/disabled.xml",
                profile.fileMissing()
        );
    }

    @Test
    void shouldDiscoverActiveByDefaultProfile() throws Exception {

        String pom = """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>profile-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>default-profile</id>
                            <activation>
                                <activeByDefault>true</activeByDefault>
                            </activation>
                        </profile>
                    </profiles>
                </project>
                """;

        List<MavenProfileDefinition> profiles =
                discovery.discover(pom, "pom.xml");

        MavenProfileDefinition profile = profiles.get(0);

        assertTrue(profile.activationPresent());
        assertTrue(profile.activeByDefault());
    }

    @Test
    void shouldDiscoverProfilesFromMultipleBuildFiles()
            throws Exception {

        String rootPom = """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>root</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>root-profile</id>
                        </profile>
                    </profiles>
                </project>
                """;

        String modulePom = """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>module</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>module-profile</id>
                        </profile>
                    </profiles>
                </project>
                """;

        List<BuildFileContent> buildFiles = List.of(
                new BuildFileContent(
                        "pom.xml",
                        "pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.ROOT_BUILD,
                        rootPom
                ),
                new BuildFileContent(
                        "pom.xml",
                        "service/pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.MODULE_BUILD,
                        modulePom
                )
        );

        List<MavenProfileDefinition> profiles =
                discovery.discover(buildFiles);

        assertEquals(2, profiles.size());

        assertTrue(profiles.stream().anyMatch(profile ->
                profile.profileId().equals("root-profile")
                        && profile.sourceFile().equals("pom.xml")
        ));

        assertTrue(profiles.stream().anyMatch(profile ->
                profile.profileId().equals("module-profile")
                        && profile.sourceFile().equals("service/pom.xml")
        ));
    }


    @Test
    void shouldPreserveNegatedPropertyActivation() throws Exception {

        String pom = """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>profile-test</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>without-debug</id>
                        <activation>
                            <property>
                                <name>!debug</name>
                            </property>
                        </activation>
                    </profile>
                </profiles>
            </project>
            """;

        List<MavenProfileDefinition> profiles =
                discovery.discover(pom, "pom.xml");

        MavenProfileDefinition profile = profiles.get(0);

        assertEquals("!debug", profile.propertyName());
        assertNull(profile.propertyValue());
    }

    @Test
    void shouldIdentifyNegatedPropertyName() throws Exception {

        String pom = """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>profile-test</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>without-debug</id>
                        <activation>
                            <property>
                                <name>!debug</name>
                            </property>
                        </activation>
                    </profile>
                </profiles>
            </project>
            """;

        MavenProfileDefinition profile =
                discovery.discover(pom, "pom.xml").get(0);

        assertEquals("!debug", profile.propertyName());
        assertTrue(profile.propertyNameNegated());
        assertFalse(profile.propertyValueNegated());
    }

    @Test
    void shouldIdentifyNegatedPropertyValue() throws Exception {

        String pom = """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>profile-test</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>non-production</id>
                        <activation>
                            <property>
                                <name>environment</name>
                                <value>!production</value>
                            </property>
                        </activation>
                    </profile>
                </profiles>
            </project>
            """;

        MavenProfileDefinition profile =
                discovery.discover(pom, "pom.xml").get(0);

        assertEquals("environment", profile.propertyName());
        assertEquals("!production", profile.propertyValue());
        assertFalse(profile.propertyNameNegated());
        assertTrue(profile.propertyValueNegated());
    }

}
