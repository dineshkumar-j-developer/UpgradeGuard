
package com.upgradeguard.dependency.discovery;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.assertEquals;
class MavenEffectiveModelBuilderTest {

    private final MavenEffectiveModelBuilder modelBuilder =
            new MavenEffectiveModelBuilder();

    @Tag("network")
    @Test
    void shouldResolveDependencyVersionFromParentPom()
            throws Exception {

        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                         https://maven.apache.org/xsd/maven-4.0.0.xsd">

                    <modelVersion>4.0.0</modelVersion>

                    <parent>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-starter-parent</artifactId>
                        <version>3.4.0</version>
                        <relativePath/>
                    </parent>

                    <groupId>com.example</groupId>
                    <artifactId>parent-test</artifactId>
                    <version>1.0.0</version>

                    <dependencies>
                        <dependency>
                            <groupId>org.springframework.boot</groupId>
                            <artifactId>spring-boot-starter-web</artifactId>
                        </dependency>
                    </dependencies>

                </project>
                """;

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(pom, "pom.xml");

        DependencyDeclaration dependency = dependencies.stream()
                .filter(d -> d.artifactId().equals(
                        "spring-boot-starter-web"))
                .findFirst()
                .orElseThrow();

        assertEquals("3.4.0", dependency.version());
    }

    @Tag("network")
    @Test
    void shouldResolveDependencyVersionFromImportedBom() throws Exception {

        String pom = """
        <project xmlns="http://maven.apache.org/POM/4.0.0">

            <modelVersion>4.0.0</modelVersion>

            <groupId>com.example</groupId>
            <artifactId>bom-test</artifactId>
            <version>1.0.0</version>

            <dependencyManagement>
                <dependencies>
                    <dependency>
                        <groupId>com.fasterxml.jackson</groupId>
                        <artifactId>jackson-bom</artifactId>
                        <version>2.18.2</version>
                        <type>pom</type>
                        <scope>import</scope>
                    </dependency>
                </dependencies>
            </dependencyManagement>

            <dependencies>
                <dependency>
                    <groupId>com.fasterxml.jackson.core</groupId>
                    <artifactId>jackson-databind</artifactId>
                </dependency>
            </dependencies>

        </project>
        """;

        DependencyDiscoveryResult result =
                modelBuilder.buildWithDiagnostics(
                        List.of(
                                new BuildFileContent(
                                        "pom.xml",
                                        "pom.xml",
                                        BuildTool.MAVEN,
                                        DependencyFileRole.ROOT_BUILD,
                                        pom
                                )
                        )
                );

        // Verify the actual dependency version.
        DependencyDeclaration dependency =
                result.dependencies().stream()
                        .filter(d ->
                                d.artifactId().equals("jackson-databind")
                        )
                        .findFirst()
                        .orElseThrow();

        assertEquals("2.18.2", dependency.version());

        // Verify the BOM-managed dependency.
        ManagedDependency managedDependency =
                result.managedDependencies().stream()
                        .filter(d ->
                                d.artifactId().equals("jackson-databind")
                        )
                        .findFirst()
                        .orElseThrow();

        assertEquals("2.18.2", managedDependency.version());

        // Verify the imported BOM.
        ImportedBom importedBom =
                result.importedBoms().stream()
                        .filter(bom ->
                                bom.artifactId().equals("jackson-bom")
                        )
                        .findFirst()
                        .orElseThrow();

        assertEquals("pom.xml", importedBom.importingPom());
        assertEquals(
                "com.fasterxml.jackson",
                importedBom.groupId()
        );
        assertEquals("jackson-bom", importedBom.artifactId());
        assertEquals("2.18.2", importedBom.version());

        assertEquals(1, result.importedBoms().size());
    }

    @Test
    void shouldResolveDependencyVersionFromLocalParentPom()
            throws Exception {

        String parentPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">

                <modelVersion>4.0.0</modelVersion>

                <groupId>com.example</groupId>
                <artifactId>parent-project</artifactId>
                <version>1.0.0</version>
                <packaging>pom</packaging>

                <dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>org.apache.commons</groupId>
                            <artifactId>commons-lang3</artifactId>
                            <version>3.17.0</version>
                        </dependency>
                    </dependencies>
                </dependencyManagement>

            </project>
            """;

        String childPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">

                <modelVersion>4.0.0</modelVersion>

                <parent>
                    <groupId>com.example</groupId>
                    <artifactId>parent-project</artifactId>
                    <version>1.0.0</version>
                    <relativePath>../pom.xml</relativePath>
                </parent>

                <artifactId>service</artifactId>

                <dependencies>
                    <dependency>
                        <groupId>org.apache.commons</groupId>
                        <artifactId>commons-lang3</artifactId>
                    </dependency>
                </dependencies>

            </project>
            """;

        List<BuildFileContent> buildFiles = List.of(

                new BuildFileContent(
                        "pom.xml",
                        "pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.ROOT_BUILD,
                        parentPom
                ),

                new BuildFileContent(
                        "pom.xml",
                        "service/pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.MODULE_BUILD,
                        childPom
                )
        );

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(buildFiles);

        DependencyDeclaration dependency = dependencies.stream()
                .filter(d -> d.artifactId().equals("commons-lang3"))
                .filter(d -> d.sourceFile().equals("service/pom.xml"))
                .findFirst()
                .orElseThrow();

        assertEquals("3.17.0", dependency.version());
    }

    @Test
    void shouldDiscoverDependenciesSeparatelyForMultipleModules()
            throws Exception {

        String parentPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>

                <groupId>com.example</groupId>
                <artifactId>multi-module-project</artifactId>
                <version>1.0.0</version>
                <packaging>pom</packaging>

                <modules>
                    <module>common</module>
                    <module>user-service</module>
                    <module>payment-service</module>
                </modules>

                <dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>org.apache.commons</groupId>
                            <artifactId>commons-lang3</artifactId>
                            <version>3.17.0</version>
                        </dependency>
                    </dependencies>
                </dependencyManagement>
            </project>
            """;

        String commonPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>

                <parent>
                    <groupId>com.example</groupId>
                    <artifactId>multi-module-project</artifactId>
                    <version>1.0.0</version>
                    <relativePath>../pom.xml</relativePath>
                </parent>

                <artifactId>common</artifactId>

                <dependencies>
                    <dependency>
                        <groupId>org.apache.commons</groupId>
                        <artifactId>commons-lang3</artifactId>
                    </dependency>
                </dependencies>
            </project>
            """;

        String userServicePom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>

                <parent>
                    <groupId>com.example</groupId>
                    <artifactId>multi-module-project</artifactId>
                    <version>1.0.0</version>
                    <relativePath>../pom.xml</relativePath>
                </parent>

                <artifactId>user-service</artifactId>

                <dependencies>
                    <dependency>
                        <groupId>org.apache.commons</groupId>
                        <artifactId>commons-lang3</artifactId>
                    </dependency>
                </dependencies>
            </project>
            """;

        String paymentServicePom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>

                <parent>
                    <groupId>com.example</groupId>
                    <artifactId>multi-module-project</artifactId>
                    <version>1.0.0</version>
                    <relativePath>../pom.xml</relativePath>
                </parent>

                <artifactId>payment-service</artifactId>

                <dependencies>
                    <dependency>
                        <groupId>org.apache.commons</groupId>
                        <artifactId>commons-lang3</artifactId>
                    </dependency>
                </dependencies>
            </project>
            """;

        List<BuildFileContent> buildFiles = List.of(
                new BuildFileContent(
                        "pom.xml", "pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.ROOT_BUILD,
                        parentPom
                ),
                new BuildFileContent(
                        "pom.xml", "common/pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.MODULE_BUILD,
                        commonPom
                ),
                new BuildFileContent(
                        "pom.xml", "user-service/pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.MODULE_BUILD,
                        userServicePom
                ),
                new BuildFileContent(
                        "pom.xml", "payment-service/pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.MODULE_BUILD,
                        paymentServicePom
                )
        );

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(buildFiles);

        List<DependencyDeclaration> commonsDependencies =
                dependencies.stream()
                        .filter(d -> d.artifactId().equals("commons-lang3"))
                        .toList();

        assertEquals(3, commonsDependencies.size());

        assertTrue(commonsDependencies.stream()
                .allMatch(d -> "3.17.0".equals(d.version())));

        assertEquals(
                3,
                commonsDependencies.stream()
                        .map(DependencyDeclaration::sourceFile)
                        .distinct()
                        .count()
        );
    }

    @Test
    void shouldPreserveDependencyWithMissingVersion()
            throws Exception {

        String pom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">

                <modelVersion>4.0.0</modelVersion>

                <groupId>com.example</groupId>
                <artifactId>missing-version-test</artifactId>
                <version>1.0.0</version>

                <dependencies>
                    <dependency>
                        <groupId>com.example</groupId>
                        <artifactId>custom-library</artifactId>
                    </dependency>
                </dependencies>

            </project>
            """;

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(pom, "pom.xml");

        DependencyDeclaration dependency = dependencies.stream()
                .filter(d -> d.artifactId().equals("custom-library"))
                .findFirst()
                .orElseThrow();

        assertNull(dependency.version());
    }

    @Test
    void shouldReturnDiagnosticWhenDependencyVersionIsMissing()
            throws Exception {

        String pom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">

                <modelVersion>4.0.0</modelVersion>

                <groupId>com.example</groupId>
                <artifactId>diagnostic-test</artifactId>
                <version>1.0.0</version>

                <dependencies>
                    <dependency>
                        <groupId>com.example</groupId>
                        <artifactId>custom-library</artifactId>
                    </dependency>
                </dependencies>

            </project>
            """;

        BuildFileContent buildFile = new BuildFileContent(
                "pom.xml",
                "pom.xml",
                BuildTool.MAVEN,
                DependencyFileRole.ROOT_BUILD,
                pom
        );

        DependencyDiscoveryResult result =
                modelBuilder.buildWithDiagnostics(
                        List.of(buildFile)
                );

        assertEquals(1, result.dependencies().size());

        assertNull(result.dependencies().get(0).version());

        assertEquals(1, result.diagnostics().size());

        DiscoveryDiagnostic diagnostic =
                result.diagnostics().get(0);

        assertEquals("pom.xml", diagnostic.sourceFile());
        assertEquals("WARNING", diagnostic.severity());

        assertTrue(
                diagnostic.message().contains("partial model")
        );
    }

    @Test
    void shouldClassifyParentDependencyAsInheritedInChildPom() throws IOException {

        String parentPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0"
                     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                     xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                     https://maven.apache.org/xsd/maven-4.0.0.xsd">

                <modelVersion>4.0.0</modelVersion>

                <groupId>com.example</groupId>
                <artifactId>parent-project</artifactId>
                <version>1.0.0</version>
                <packaging>pom</packaging>

                <dependencies>
                    <dependency>
                        <groupId>org.junit.jupiter</groupId>
                        <artifactId>junit-jupiter</artifactId>
                        <version>5.14.4</version>
                        <scope>test</scope>
                    </dependency>
                </dependencies>

            </project>
            """;

        String childPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0"
                     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                     xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                     https://maven.apache.org/xsd/maven-4.0.0.xsd">

                <modelVersion>4.0.0</modelVersion>

                <parent>
                    <groupId>com.example</groupId>
                    <artifactId>parent-project</artifactId>
                    <version>1.0.0</version>
                    <relativePath>../pom.xml</relativePath>
                </parent>

                <artifactId>child-module</artifactId>

            </project>
            """;

        List<BuildFileContent> buildFiles = List.of(

                new BuildFileContent(
                        "pom.xml",
                        "pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.ROOT_BUILD,
                        parentPom
                ),

                new BuildFileContent(
                        "pom.xml",
                        "child/pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.MODULE_BUILD,
                        childPom
                )
        );

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(buildFiles);

        DependencyDeclaration inheritedDependency =
                dependencies.stream()
                        .filter(dependency ->
                                dependency.sourceFile().equals("child/pom.xml")
                        )
                        .filter(dependency ->
                                dependency.artifactId().equals("junit-jupiter")
                        )
                        .findFirst()
                        .orElseThrow();

        assertEquals("INHERITED", inheritedDependency.declarationType());
        assertEquals("5.14.4", inheritedDependency.version());
    }


    @Test
    void shouldClassifyChildOverrideAsDirect() throws IOException {

        String parentPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>parent-project</artifactId>
                <version>1.0.0</version>
                <packaging>pom</packaging>

                <dependencies>
                    <dependency>
                        <groupId>org.junit.jupiter</groupId>
                        <artifactId>junit-jupiter</artifactId>
                        <version>5.14.4</version>
                        <scope>test</scope>
                    </dependency>
                </dependencies>
            </project>
            """;

        String childPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>

                <parent>
                    <groupId>com.example</groupId>
                    <artifactId>parent-project</artifactId>
                    <version>1.0.0</version>
                    <relativePath>../pom.xml</relativePath>
                </parent>

                <artifactId>child-module</artifactId>

                <dependencies>
                    <dependency>
                        <groupId>org.junit.jupiter</groupId>
                        <artifactId>junit-jupiter</artifactId>
                        <version>5.14.4</version>
                        <scope>test</scope>
                    </dependency>
                </dependencies>
            </project>
            """;

        List<BuildFileContent> buildFiles = List.of(
                new BuildFileContent(
                        "pom.xml",
                        "pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.ROOT_BUILD,
                        parentPom
                ),
                new BuildFileContent(
                        "pom.xml",
                        "child/pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.MODULE_BUILD,
                        childPom
                )
        );

        List<DependencyDeclaration> dependencies =
                modelBuilder.build(buildFiles);

        DependencyDeclaration childDependency =
                dependencies.stream()
                        .filter(dependency ->
                                dependency.sourceFile().equals("child/pom.xml")
                        )
                        .filter(dependency ->
                                dependency.artifactId().equals("junit-jupiter")
                        )
                        .findFirst()
                        .orElseThrow();

        assertEquals("DIRECT", childDependency.declarationType());
    }

    @Test
    void shouldDiscoverInheritedManagedDependency() throws IOException {

        String parentPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>parent-project</artifactId>
                <version>1.0.0</version>
                <packaging>pom</packaging>

                <dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>org.junit.jupiter</groupId>
                            <artifactId>junit-jupiter</artifactId>
                            <version>5.14.4</version>
                        </dependency>
                    </dependencies>
                </dependencyManagement>
            </project>
            """;

        String childPom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>

                <parent>
                    <groupId>com.example</groupId>
                    <artifactId>parent-project</artifactId>
                    <version>1.0.0</version>
                    <relativePath>../pom.xml</relativePath>
                </parent>

                <artifactId>child-module</artifactId>

                <dependencies>
                    <dependency>
                        <groupId>org.junit.jupiter</groupId>
                        <artifactId>junit-jupiter</artifactId>
                    </dependency>
                </dependencies>
            </project>
            """;

        List<BuildFileContent> buildFiles = List.of(
                new BuildFileContent(
                        "pom.xml",
                        "pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.ROOT_BUILD,
                        parentPom
                ),
                new BuildFileContent(
                        "pom.xml",
                        "child/pom.xml",
                        BuildTool.MAVEN,
                        DependencyFileRole.MODULE_BUILD,
                        childPom
                )
        );

        DependencyDiscoveryResult result =
                modelBuilder.buildWithDiagnostics(buildFiles);

        ManagedDependency managedDependency =
                result.managedDependencies().stream()
                        .filter(dependency ->
                                dependency.sourceFile().equals("child/pom.xml")
                        )
                        .filter(dependency ->
                                dependency.artifactId().equals("junit-jupiter")
                        )
                        .findFirst()
                        .orElseThrow();

        assertEquals("5.14.4", managedDependency.version());
        assertEquals("INHERITED", managedDependency.managementType());

        DependencyDeclaration actualDependency =
                result.dependencies().stream()
                        .filter(dependency ->
                                dependency.sourceFile().equals("child/pom.xml")
                        )
                        .filter(dependency ->
                                dependency.artifactId().equals("junit-jupiter")
                        )
                        .findFirst()
                        .orElseThrow();

        assertEquals("5.14.4", actualDependency.version());
        assertEquals("DIRECT", actualDependency.declarationType());
    }


}
