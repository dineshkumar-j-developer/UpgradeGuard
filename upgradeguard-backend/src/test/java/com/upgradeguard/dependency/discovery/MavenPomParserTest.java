
package com.upgradeguard.dependency.discovery;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MavenPomParserTest {

    private final MavenPomParser parser = new MavenPomParser();

    @Test
    void shouldExtractDirectDependencies() throws Exception {

        String pomContent = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>

                    <dependencies>
                        <dependency>
                            <groupId>org.springframework.boot</groupId>
                            <artifactId>spring-boot-starter-web</artifactId>
                            <version>3.4.0</version>
                        </dependency>

                        <dependency>
                            <groupId>org.postgresql</groupId>
                            <artifactId>postgresql</artifactId>
                            <version>42.7.4</version>
                            <scope>runtime</scope>
                            <optional>true</optional>
                        </dependency>
                    </dependencies>
                </project>
                """;

        List<DependencyDeclaration> dependencies =
                parser.parse(pomContent, "pom.xml");

        assertEquals(2, dependencies.size());

        DependencyDeclaration first = dependencies.get(0);

        assertEquals("org.springframework.boot", first.groupId());
        assertEquals("spring-boot-starter-web", first.artifactId());
        assertEquals("3.4.0", first.version());
        assertEquals("compile", first.scope());
        assertFalse(first.optional());

        DependencyDeclaration second = dependencies.get(1);

        assertEquals("org.postgresql", second.groupId());
        assertEquals("postgresql", second.artifactId());
        assertEquals("42.7.4", second.version());
        assertEquals("runtime", second.scope());
        assertTrue(second.optional());
    }

    @Test
    void shouldIgnoreDependencyManagement() throws Exception {

        String pomContent = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>org.example</groupId>
                                <artifactId>managed-library</artifactId>
                                <version>2.0.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>

                    <dependencies>
                        <dependency>
                            <groupId>org.example</groupId>
                            <artifactId>actual-library</artifactId>
                            <version>1.0.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        List<DependencyDeclaration> dependencies =
                parser.parse(pomContent, "pom.xml");

        assertEquals(1, dependencies.size());

        assertEquals(
                "actual-library",
                dependencies.get(0).artifactId()
        );
    }

    @Test
    void shouldResolveMavenProperties() throws Exception {

        String pomContent = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">

                    <properties>
                        <spring.version>3.4.0</spring.version>
                        <web.version>${spring.version}</web.version>
                    </properties>

                    <dependencies>
                        <dependency>
                            <groupId>org.springframework.boot</groupId>
                            <artifactId>spring-boot-starter-web</artifactId>
                            <version>${web.version}</version>
                        </dependency>
                    </dependencies>

                </project>
                """;

        List<DependencyDeclaration> dependencies =
                parser.parse(pomContent, "pom.xml");

        assertEquals(1, dependencies.size());

        assertEquals(
                "3.4.0",
                dependencies.get(0).version()
        );
    }

    @Test
    void shouldPreserveUnresolvedProperties() throws Exception {

        String pomContent = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">

                    <dependencies>
                        <dependency>
                            <groupId>org.example</groupId>
                            <artifactId>example-library</artifactId>
                            <version>${unknown.version}</version>
                        </dependency>
                    </dependencies>

                </project>
                """;

        List<DependencyDeclaration> dependencies =
                parser.parse(pomContent, "pom.xml");

        assertEquals(1, dependencies.size());

        assertEquals(
                "${unknown.version}",
                dependencies.get(0).version()
        );
    }

    @Test
    void shouldPreserveCircularPropertyReferences() throws Exception {

        String pomContent = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">

                    <properties>
                        <version.a>${version.b}</version.a>
                        <version.b>${version.a}</version.b>
                    </properties>

                    <dependencies>
                        <dependency>
                            <groupId>org.example</groupId>
                            <artifactId>example-library</artifactId>
                            <version>${version.a}</version>
                        </dependency>
                    </dependencies>

                </project>
                """;

        List<DependencyDeclaration> dependencies =
                parser.parse(pomContent, "pom.xml");

        assertEquals(1, dependencies.size());

        assertTrue(
                dependencies.get(0).version().contains("${")
        );
    }

    @Test
    void shouldResolveVersionFromDependencyManagement() throws Exception {

        String pomContent = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">

                <dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>org.springframework</groupId>
                            <artifactId>spring-core</artifactId>
                            <version>6.2.0</version>
                        </dependency>
                    </dependencies>
                </dependencyManagement>

                <dependencies>
                    <dependency>
                        <groupId>org.springframework</groupId>
                        <artifactId>spring-core</artifactId>
                    </dependency>
                </dependencies>

            </project>
            """;

        List<DependencyDeclaration> dependencies =
                parser.parse(pomContent, "pom.xml");

        assertEquals(1, dependencies.size());

        assertEquals(
                "6.2.0",
                dependencies.get(0).version()
        );
    }
    @Test
    void shouldPreferExplicitVersionOverManagedVersion() throws Exception {

        String pomContent = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">

                <dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>org.example</groupId>
                            <artifactId>example-library</artifactId>
                            <version>2.0.0</version>
                        </dependency>
                    </dependencies>
                </dependencyManagement>

                <dependencies>
                    <dependency>
                        <groupId>org.example</groupId>
                        <artifactId>example-library</artifactId>
                        <version>1.5.0</version>
                    </dependency>
                </dependencies>

            </project>
            """;

        List<DependencyDeclaration> dependencies =
                parser.parse(pomContent, "pom.xml");

        assertEquals(
                "1.5.0",
                dependencies.get(0).version()
        );
    }
}
