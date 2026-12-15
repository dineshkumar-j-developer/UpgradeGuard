package com.upgradeguard.dependency.gradle;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyDeclaration;
import com.upgradeguard.dependency.discovery.DependencyFileRole;
import com.upgradeguard.dependency.gradle.GradleDependencyParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GradleDependencyParserTest {

    private final GradleDependencyParser parser =
            new GradleDependencyParser();

    @Test
    void shouldParseGroovyDependencies() {

        String content = """
                dependencies {
                    implementation 'org.springframework.boot:spring-boot-starter-web:3.4.0'
                    testImplementation 'org.junit.jupiter:junit-jupiter:5.11.0'
                }
                """;

        BuildFileContent buildFile = new BuildFileContent(
                "build.gradle",
                "build.gradle",
                BuildTool.GRADLE,
                DependencyFileRole.ROOT_BUILD,
                content
        );

        List<DependencyDeclaration> dependencies =
                parser.parse(buildFile);

        assertEquals(2, dependencies.size());

        assertEquals("org.springframework.boot",
                dependencies.get(0).groupId());

        assertEquals("spring-boot-starter-web",
                dependencies.get(0).artifactId());

        assertEquals("3.4.0",
                dependencies.get(0).version());

        assertEquals("implementation",
                dependencies.get(0).scope());
    }

    @Test
    void shouldParseKotlinDependencies() {

        String content = """
                dependencies {
                    implementation("org.springframework.boot:spring-boot-starter-web:3.4.0")
                    testImplementation("org.junit.jupiter:junit-jupiter:5.11.0")
                }
                """;

        BuildFileContent buildFile = new BuildFileContent(
                "build.gradle.kts",
                "build.gradle.kts",
                BuildTool.GRADLE_KOTLIN,
                DependencyFileRole.ROOT_BUILD,
                content
        );

        List<DependencyDeclaration> dependencies =
                parser.parse(buildFile);

        assertEquals(2, dependencies.size());

        assertEquals("org.springframework.boot",
                dependencies.get(0).groupId());

        assertEquals("spring-boot-starter-web",
                dependencies.get(0).artifactId());

        assertEquals("3.4.0",
                dependencies.get(0).version());

        assertEquals("implementation",
                dependencies.get(0).scope());
    }

    @Test
    void shouldReturnEmptyListForMavenBuildFile() {

        String content = """
                <project>
                    <dependencies>
                    </dependencies>
                </project>
                """;

        BuildFileContent buildFile = new BuildFileContent(
                "pom.xml",
                "pom.xml",
                BuildTool.MAVEN,
                DependencyFileRole.ROOT_BUILD,
                content
        );

        List<DependencyDeclaration> dependencies =
                parser.parse(buildFile);

        assertTrue(dependencies.isEmpty());
    }

    @Test
    void shouldPreserveSourceFilePath() {

        String content = """
                dependencies {
                    implementation 'com.google.guava:guava:33.0.0-jre'
                }
                """;

        BuildFileContent buildFile = new BuildFileContent(
                "build.gradle",
                "services/user-service/build.gradle",
                BuildTool.GRADLE,
                DependencyFileRole.MODULE_BUILD,
                content
        );

        List<DependencyDeclaration> dependencies =
                parser.parse(buildFile);

        assertEquals(1, dependencies.size());

        assertEquals(
                "services/user-service/build.gradle",
                dependencies.get(0).sourceFile()
        );
    }

    @Test
    void shouldParseDependencyWithoutVersion() {

        String content = """
            dependencies {
                implementation 'org.springframework.boot:spring-boot-starter-web'
            }
            """;

        BuildFileContent buildFile = new BuildFileContent(
                "build.gradle",
                "build.gradle",
                BuildTool.GRADLE,
                DependencyFileRole.ROOT_BUILD,
                content
        );

        List<DependencyDeclaration> dependencies =
                parser.parse(buildFile);

        assertEquals(1, dependencies.size());

        assertEquals("org.springframework.boot",
                dependencies.get(0).groupId());

        assertEquals("spring-boot-starter-web",
                dependencies.get(0).artifactId());

        assertEquals(null, dependencies.get(0).version());
    }

    @Test
    void shouldResolveGroovyVersionVariable() {

        String content = """
            ext {
                springVersion = '3.4.0'
            }

            dependencies {
                implementation "org.springframework.boot:spring-boot-starter-web:$springVersion"
            }
            """;

        BuildFileContent buildFile = new BuildFileContent(
                "build.gradle",
                "build.gradle",
                BuildTool.GRADLE,
                DependencyFileRole.ROOT_BUILD,
                content
        );

        List<DependencyDeclaration> dependencies =
                parser.parse(buildFile);

        assertEquals(1, dependencies.size());

        assertEquals("3.4.0", dependencies.get(0).version());
    }


}
