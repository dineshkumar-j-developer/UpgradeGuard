package com.upgradeguard.dependency.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiModuleAndBomModelTest {

    @TempDir
    Path localRepo;

    private final MavenEffectiveModelBuilder modelBuilder =
            new MavenEffectiveModelBuilder();

    @Test
    void shouldResolveNestedModulesWithInheritedPropertiesAndChildOverrides() throws Exception {
        String rootPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>root</artifactId>
                    <version>1.0.0</version>
                    <packaging>pom</packaging>
                    <modules>
                        <module>services</module>
                    </modules>
                    <properties>
                        <shared.version>1.2.0</shared.version>
                    </properties>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>shared-lib</artifactId>
                                <version>${shared.version}</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """;

        String servicesPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.example</groupId>
                        <artifactId>root</artifactId>
                        <version>1.0.0</version>
                        <relativePath>../pom.xml</relativePath>
                    </parent>
                    <artifactId>services</artifactId>
                    <packaging>pom</packaging>
                    <modules>
                        <module>billing</module>
                    </modules>
                </project>
                """;

        String billingPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.example</groupId>
                        <artifactId>services</artifactId>
                        <version>1.0.0</version>
                        <relativePath>../pom.xml</relativePath>
                    </parent>
                    <artifactId>billing</artifactId>
                    <dependencies>
                        <dependency>
                            <groupId>com.example</groupId>
                            <artifactId>shared-lib</artifactId>
                        </dependency>
                        <dependency>
                            <groupId>com.example</groupId>
                            <artifactId>billing-only</artifactId>
                            <version>2.0.0</version>
                        </dependency>
                    </dependencies>
                    <profiles>
                        <profile>
                            <id>billing-override</id>
                            <activation>
                                <property>
                                    <name>overrideShared</name>
                                    <value>true</value>
                                </property>
                            </activation>
                            <properties>
                                <shared.version>1.9.0</shared.version>
                            </properties>
                        </profile>
                    </profiles>
                </project>
                """;

        List<BuildFileContent> buildFiles = List.of(
                new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, rootPom),
                new BuildFileContent("pom.xml", "services/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, servicesPom),
                new BuildFileContent("pom.xml", "services/billing/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, billingPom)
        );

        MavenBuildContext defaultCtx = new MavenBuildContext(
                "21", null, null, null, null,
                Map.of(), Map.of(), null, Set.of(), Set.of()
        );
        DependencyDiscoveryResult defaultResult =
                modelBuilder.buildWithDiagnostics(buildFiles, defaultCtx, localRepo);

        assertTrue(defaultResult.diagnostics().isEmpty());
        assertTrue(defaultResult.dependencies().stream()
                .anyMatch(d -> "services/billing/pom.xml".equals(d.sourceFile())
                        && "shared-lib".equals(d.artifactId())
                        && "1.2.0".equals(d.version())));
        assertTrue(defaultResult.dependencies().stream()
                .anyMatch(d -> "services/billing/pom.xml".equals(d.sourceFile())
                        && "billing-only".equals(d.artifactId())));
        assertFalse(defaultResult.dependencies().stream()
                .anyMatch(d -> "pom.xml".equals(d.sourceFile())
                        && "billing-only".equals(d.artifactId())));
        assertTrue(defaultResult.managedDependencies().stream()
                .anyMatch(m -> "services/billing/pom.xml".equals(m.sourceFile())
                        && "shared-lib".equals(m.artifactId())
                        && "PARENT_POM".equals(m.managementSource())));

        MavenBuildContext overrideCtx = new MavenBuildContext(
                "21", null, null, null, null,
                Map.of(), Map.of("overrideShared", "true"), null, Set.of(), Set.of()
        );
        DependencyDiscoveryResult overrideResult =
                modelBuilder.buildWithDiagnostics(buildFiles, overrideCtx, localRepo);

        assertTrue(overrideResult.dependencies().stream()
                .anyMatch(d -> "services/billing/pom.xml".equals(d.sourceFile())
                        && "shared-lib".equals(d.artifactId())
                        && "1.9.0".equals(d.version())));
    }

    @Test
    void shouldResolveMultipleImportedBomsFromLocalRepositoryWithAccurateProvenance() throws Exception {
        installPom("com.bom", "bom-a", "1.0.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.bom</groupId>
                    <artifactId>bom-a</artifactId>
                    <version>1.0.0</version>
                    <packaging>pom</packaging>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.lib</groupId>
                                <artifactId>alpha</artifactId>
                                <version>1.1.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """);
        installPom("com.bom", "bom-b", "2.0.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.bom</groupId>
                    <artifactId>bom-b</artifactId>
                    <version>2.0.0</version>
                    <packaging>pom</packaging>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.lib</groupId>
                                <artifactId>beta</artifactId>
                                <version>2.2.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """);

        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>multi-bom-app</artifactId>
                    <version>1.0.0</version>
                    <properties>
                        <bom.b.version>2.0.0</bom.b.version>
                    </properties>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.bom</groupId>
                                <artifactId>bom-a</artifactId>
                                <version>1.0.0</version>
                                <type>pom</type>
                                <scope>import</scope>
                            </dependency>
                            <dependency>
                                <groupId>com.bom</groupId>
                                <artifactId>bom-b</artifactId>
                                <version>${bom.b.version}</version>
                                <type>pom</type>
                                <scope>import</scope>
                            </dependency>
                            <dependency>
                                <groupId>com.lib</groupId>
                                <artifactId>local-override</artifactId>
                                <version>9.0.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>alpha</artifactId>
                        </dependency>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>beta</artifactId>
                        </dependency>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>local-override</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """;

        DependencyDiscoveryResult result = modelBuilder.buildWithDiagnostics(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, appPom)),
                null,
                localRepo
        );

        assertTrue(result.diagnostics().isEmpty());
        assertEquals(2, result.importedBoms().size());

        assertTrue(result.dependencies().stream()
                .anyMatch(d -> "alpha".equals(d.artifactId()) && "1.1.0".equals(d.version())));
        assertTrue(result.dependencies().stream()
                .anyMatch(d -> "beta".equals(d.artifactId()) && "2.2.0".equals(d.version())));
        assertTrue(result.dependencies().stream()
                .anyMatch(d -> "local-override".equals(d.artifactId()) && "9.0.0".equals(d.version())));

        assertTrue(result.managedDependencies().stream()
                .anyMatch(m -> "alpha".equals(m.artifactId()) && "IMPORTED_BOM".equals(m.managementSource())));
        assertTrue(result.managedDependencies().stream()
                .anyMatch(m -> "beta".equals(m.artifactId()) && "IMPORTED_BOM".equals(m.managementSource())));
        assertTrue(result.managedDependencies().stream()
                .anyMatch(m -> "local-override".equals(m.artifactId()) && "LOCAL".equals(m.managementSource())));
    }

    @Test
    void shouldReportDiagnosticsForMissingParentPomAndMissingBom() throws Exception {
        String missingParentPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>com.missing</groupId>
                        <artifactId>no-such-parent</artifactId>
                        <version>1.0.0</version>
                        <relativePath/>
                    </parent>
                    <artifactId>orphan-child</artifactId>
                </project>
                """;

        String missingBomPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>missing-bom-app</artifactId>
                    <version>1.0.0</version>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.missing</groupId>
                                <artifactId>no-such-bom</artifactId>
                                <version>1.0.0</version>
                                <type>pom</type>
                                <scope>import</scope>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """;

        DependencyDiscoveryResult result = modelBuilder.buildWithDiagnostics(
                List.of(
                        new BuildFileContent("pom.xml", "orphan/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, missingParentPom),
                        new BuildFileContent("pom.xml", "bom/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, missingBomPom)
                ),
                null,
                localRepo
        );

        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> "orphan/pom.xml".equals(d.sourceFile())
                        && d.message().contains("no-such-parent")));
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> "bom/pom.xml".equals(d.sourceFile())
                        && d.message().contains("no-such-bom")));
    }

    private void installPom(String groupId, String artifactId, String version, String pomXml)
            throws IOException {
        Path dir = localRepo.resolve(groupId.replace('.', '/'))
                .resolve(artifactId)
                .resolve(version);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(artifactId + "-" + version + ".pom"), pomXml);
    }
}
