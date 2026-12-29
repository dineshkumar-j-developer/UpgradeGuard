package com.upgradeguard.upgrade.service;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyFileRole;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.upgrade.dto.UpgradeApplicationStatus;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import com.upgradeguard.upgrade.dto.VersionControlSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenPomVersionUpdaterTest {

    @TempDir
    Path localRepo;

    private final MavenPomVersionUpdater updater = new MavenPomVersionUpdater();

    @Test
    void shouldUpgradeDirectDependencyAndPreserveUnrelatedContentAndSnapshotImmutability() throws Exception {
        String originalPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <!-- Keep this comment intact -->
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>target</artifactId>
                            <version>1.0.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>unrelated</artifactId>
                            <version>1.0.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;
        List<BuildFileContent> original = List.of(
                new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, originalPom)
        );

        MavenPomVersionUpdater.UpdateResult result = updater.applyUpgrades(
                original,
                List.of(new UpgradeProposalInput("com.lib", "target", "2.0.0", null, null, null, null)),
                localRepo
        );

        AppliedUpgradeResponse res = result.upgradeResults().get(0);
        assertEquals(UpgradeApplicationStatus.APPLIED, res.status());
        assertEquals(VersionControlSource.DIRECT_DEPENDENCY, res.controlSource());
        assertEquals("1.0.0", res.previousVersion());
        assertEquals("2.0.0", res.updatedVersion());

        String updatedPom = result.updatedBuildFiles().get(0).content();
        assertTrue(updatedPom.contains("<!-- Keep this comment intact -->"));
        assertTrue(updatedPom.contains("<artifactId>target</artifactId>\n            <version>2.0.0</version>"));
        assertTrue(updatedPom.contains("<artifactId>unrelated</artifactId>\n            <version>1.0.0</version>"));
        assertTrue(updatedPom.contains("<version>1.0.0</version>\n    <dependencies>"));
        // Original snapshot is completely untouched.
        assertEquals(originalPom, original.get(0).content());
    }

    @Test
    void shouldUpgradePropertyControlledAndDependencyManagementVersions() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>prop-dm</artifactId>
                    <version>1.0.0</version>
                    <properties>
                        <alpha.version>1.0.0</alpha.version>
                    </properties>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.lib</groupId>
                                <artifactId>beta</artifactId>
                                <version>3.0.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>alpha</artifactId>
                            <version>${alpha.version}</version>
                        </dependency>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>beta</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """;

        MavenPomVersionUpdater.UpdateResult result = updater.applyUpgrades(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, pom)),
                List.of(
                        new UpgradeProposalInput("com.lib", "alpha", "1.5.0", null, null, null, null),
                        new UpgradeProposalInput("com.lib", "beta", "3.2.0", null, null, null, null)
                ),
                localRepo
        );

        assertEquals(UpgradeApplicationStatus.APPLIED, result.upgradeResults().get(0).status());
        assertEquals(VersionControlSource.PROPERTY, result.upgradeResults().get(0).controlSource());
        assertEquals("alpha.version", result.upgradeResults().get(0).propertyName());

        assertEquals(UpgradeApplicationStatus.APPLIED, result.upgradeResults().get(1).status());
        assertEquals(VersionControlSource.DEPENDENCY_MANAGEMENT, result.upgradeResults().get(1).controlSource());

        String updated = result.updatedBuildFiles().get(0).content();
        assertTrue(updated.contains("<alpha.version>1.5.0</alpha.version>"));
        assertTrue(updated.contains("<version>${alpha.version}</version>"));
        assertTrue(updated.contains("<artifactId>beta</artifactId>\n                <version>3.2.0</version>"));
    }

    @Test
    void shouldRefuseToSilentlyModifyImportedBomManagedDependency() throws Exception {
        installPom("com.bom", "sample-bom", "1.0.0", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.bom</groupId>
                    <artifactId>sample-bom</artifactId>
                    <version>1.0.0</version>
                    <packaging>pom</packaging>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.lib</groupId>
                                <artifactId>bom-lib</artifactId>
                                <version>4.0.0</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                </project>
                """);
        String appPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>bom-app</artifactId>
                    <version>1.0.0</version>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.bom</groupId>
                                <artifactId>sample-bom</artifactId>
                                <version>1.0.0</version>
                                <type>pom</type>
                                <scope>import</scope>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>bom-lib</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """;

        MavenPomVersionUpdater.UpdateResult result = updater.applyUpgrades(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, appPom)),
                List.of(new UpgradeProposalInput("com.lib", "bom-lib", "5.0.0", null, null, null, null)),
                localRepo
        );

        AppliedUpgradeResponse res = result.upgradeResults().get(0);
        assertEquals(UpgradeApplicationStatus.UNSUPPORTED, res.status());
        assertEquals(VersionControlSource.IMPORTED_BOM, res.controlSource());
        assertEquals(appPom, result.updatedBuildFiles().get(0).content());
    }

    @Test
    void shouldUpgradeProfileSpecificDeclarationAndDetectAmbiguousMultiModuleAndSharedProperty() throws Exception {
        String rootPom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>root</artifactId>
                    <version>1.0.0</version>
                    <packaging>pom</packaging>
                    <properties>
                        <shared.ver>1.0.0</shared.ver>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>shared-a</artifactId>
                            <version>${shared.ver}</version>
                        </dependency>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>shared-b</artifactId>
                            <version>${shared.ver}</version>
                        </dependency>
                    </dependencies>
                </project>
                """;
        String modA = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>mod-a</artifactId>
                    <version>1.0.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>dup</artifactId>
                            <version>1.0.0</version>
                        </dependency>
                    </dependencies>
                    <profiles>
                        <profile>
                            <id>ci</id>
                            <dependencies>
                                <dependency>
                                    <groupId>com.lib</groupId>
                                    <artifactId>ci-tool</artifactId>
                                    <version>2.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;
        String modB = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>mod-b</artifactId>
                    <version>1.0.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>dup</artifactId>
                            <version>1.0.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;

        List<BuildFileContent> files = List.of(
                new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, rootPom),
                new BuildFileContent("pom.xml", "mod-a/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, modA),
                new BuildFileContent("pom.xml", "mod-b/pom.xml", BuildTool.MAVEN, DependencyFileRole.MODULE_BUILD, modB)
        );

        MavenPomVersionUpdater.UpdateResult result = updater.applyUpgrades(
                files,
                List.of(
                        new UpgradeProposalInput("com.lib", "ci-tool", "2.5.0", null, null, "mod-a/pom.xml", "ci"),
                        new UpgradeProposalInput("com.lib", "dup", "2.0.0", null, null, null, null),
                        new UpgradeProposalInput("com.lib", "shared-a", "2.0.0", null, null, null, null)
                ),
                localRepo
        );

        assertEquals(UpgradeApplicationStatus.APPLIED, result.upgradeResults().get(0).status());
        assertEquals(VersionControlSource.PROFILE_DIRECT_DEPENDENCY, result.upgradeResults().get(0).controlSource());
        assertTrue(result.updatedBuildFiles().get(1).content().contains("<version>2.5.0</version>"));

        assertEquals(UpgradeApplicationStatus.AMBIGUOUS, result.upgradeResults().get(1).status());
        assertEquals(2, result.upgradeResults().get(1).candidates().size());

        assertEquals(UpgradeApplicationStatus.AMBIGUOUS, result.upgradeResults().get(2).status());
        assertTrue(result.upgradeResults().get(2).message().contains("shared.ver"));
        // Shared property must remain untouched.
        assertTrue(result.updatedBuildFiles().get(0).content().contains("<shared.ver>1.0.0</shared.ver>"));
    }

    @Test
    void shouldReportNotFoundAndUnchangedStatuses() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>status-test</artifactId>
                    <version>1.0.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.lib</groupId>
                            <artifactId>same</artifactId>
                            <version>1.0.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """;
        MavenPomVersionUpdater.UpdateResult result = updater.applyUpgrades(
                List.of(new BuildFileContent("pom.xml", "pom.xml", BuildTool.MAVEN, DependencyFileRole.ROOT_BUILD, pom)),
                List.of(
                        new UpgradeProposalInput("com.lib", "same", "1.0.0", null, null, null, null),
                        new UpgradeProposalInput("com.lib", "absent", "2.0.0", null, null, null, null)
                ),
                localRepo
        );

        assertEquals(UpgradeApplicationStatus.UNCHANGED, result.upgradeResults().get(0).status());
        assertEquals(UpgradeApplicationStatus.NOT_FOUND, result.upgradeResults().get(1).status());
        assertFalse(result.upgradeResults().get(1).message().isBlank());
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
