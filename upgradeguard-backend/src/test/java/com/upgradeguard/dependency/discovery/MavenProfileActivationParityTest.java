
package com.upgradeguard.dependency.discovery;

import org.apache.maven.model.building.DefaultModelBuilderFactory;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MavenProfileActivationParityTest {

    @TempDir
    Path tempDirectory;

    @Test
    void shouldMatchMavenForJdkPrefixActivation() throws Exception {

        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                         https://maven.apache.org/xsd/maven-4.0.0.xsd">

                    <modelVersion>4.0.0</modelVersion>
                    <groupId>com.example</groupId>
                    <artifactId>profile-test</artifactId>
                    <version>1.0.0</version>

                    <profiles>
                        <profile>
                            <id>jdk-21-profile</id>

                            <activation>
                                <jdk>21</jdk>
                            </activation>

                            <dependencies>
                                <dependency>
                                    <groupId>com.example</groupId>
                                    <artifactId>jdk-21-marker</artifactId>
                                    <version>1.0.0</version>
                                </dependency>
                            </dependencies>
                        </profile>
                    </profiles>
                </project>
                """;

        Path pomFile = tempDirectory.resolve("pom.xml");

        Files.writeString(pomFile, pom);

        Properties systemProperties = new Properties();
        systemProperties.setProperty("java.version", "21.0.8");

        DefaultModelBuildingRequest request =
                new DefaultModelBuildingRequest();

        request.setPomFile(pomFile.toFile());
        request.setSystemProperties(systemProperties);
        request.setValidationLevel(
                DefaultModelBuildingRequest.VALIDATION_LEVEL_MINIMAL
        );

        ModelBuildingResult result =
                new DefaultModelBuilderFactory()
                        .newInstance()
                        .build(request);

        boolean mavenActivated =
                result.getEffectiveModel()
                        .getDependencies()
                        .stream()
                        .anyMatch(dependency ->
                                dependency.getArtifactId()
                                        .equals("jdk-21-marker")
                        );

        MavenProfileDiscovery discovery =
                new MavenProfileDiscovery();

        List<MavenProfileDefinition> profiles =
                discovery.discover(pom, "pom.xml");

        MavenBuildContext context =
                new MavenBuildContext(
                        "21.0.8",
                        null,
                        null,
                        null,
                        null,
                        Map.of("java.version", "21.0.8"),
                        tempDirectory,
                        Set.of(),
                        Set.of()
                );

        boolean evaluatorActivated =
                new MavenProfileActivationEvaluator()
                        .evaluate(profiles, context)
                        .stream()
                        .anyMatch(profile ->
                                profile.profileId()
                                        .equals("jdk-21-profile")
                        );

        assertEquals(
                mavenActivated,
                evaluatorActivated,
                "Our evaluator must match Maven's JDK profile activation"
        );
    }

    @Test
    void shouldMatchMavenForJdkVersionRangeActivation() throws Exception {

        String pom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0"
                     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                     xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                     https://maven.apache.org/xsd/maven-4.0.0.xsd">

                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>profile-range-test</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>jdk-range-profile</id>
                        <activation>
                            <jdk>[21,22)</jdk>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>jdk-range-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                </profiles>
            </project>
            """;

        Path pomFile = tempDirectory.resolve("range-pom.xml");
        Files.writeString(pomFile, pom);

        for (String jdk : List.of("20.0.2", "21.0.8", "21.0.9", "22.0.0")) {

            Properties properties = new Properties();
            properties.setProperty("java.version", jdk);

            DefaultModelBuildingRequest request =
                    new DefaultModelBuildingRequest();

            request.setPomFile(pomFile.toFile());
            request.setSystemProperties(properties);
            request.setValidationLevel(
                    DefaultModelBuildingRequest.VALIDATION_LEVEL_MINIMAL
            );

            ModelBuildingResult result =
                    new DefaultModelBuilderFactory()
                            .newInstance()
                            .build(request);

            boolean mavenActivated =
                    result.getEffectiveModel()
                            .getDependencies()
                            .stream()
                            .anyMatch(dependency ->
                                    dependency.getArtifactId()
                                            .equals("jdk-range-marker")
                            );

            List<MavenProfileDefinition> profiles =
                    new MavenProfileDiscovery()
                            .discover(pom, "range-pom.xml");

            MavenBuildContext context =
                    new MavenBuildContext(
                            jdk,
                            null,
                            null,
                            null,
                            null,
                            Map.of("java.version", jdk),
                            tempDirectory,
                            Set.of(),
                            Set.of()
                    );

            boolean evaluatorActivated =
                    new MavenProfileActivationEvaluator()
                            .evaluate(profiles, context)
                            .stream()
                            .anyMatch(profile ->
                                    profile.profileId()
                                            .equals("jdk-range-profile")
                            );

            assertEquals(
                    mavenActivated,
                    evaluatorActivated,
                    "Activation mismatch for JDK version: " + jdk
            );
        }
    }

    @Test
    void shouldMatchMavenForNegatedJdkActivation() throws Exception {

        String pom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0"
                     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                     xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                     https://maven.apache.org/xsd/maven-4.0.0.xsd">

                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>profile-negated-test</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>not-jdk-21-profile</id>
                        <activation>
                            <jdk>!21</jdk>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>not-jdk-21-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                </profiles>
            </project>
            """;

        Path pomFile = tempDirectory.resolve("negated-pom.xml");
        Files.writeString(pomFile, pom);

        for (String jdk : List.of("17.0.12", "21.0.8", "22.0.0")) {

            Properties properties = new Properties();
            properties.setProperty("java.version", jdk);

            DefaultModelBuildingRequest request =
                    new DefaultModelBuildingRequest();

            request.setPomFile(pomFile.toFile());
            request.setSystemProperties(properties);
            request.setValidationLevel(
                    DefaultModelBuildingRequest.VALIDATION_LEVEL_MINIMAL
            );

            ModelBuildingResult result =
                    new DefaultModelBuilderFactory()
                            .newInstance()
                            .build(request);

            boolean mavenActivated =
                    result.getEffectiveModel()
                            .getDependencies()
                            .stream()
                            .anyMatch(dependency ->
                                    dependency.getArtifactId()
                                            .equals("not-jdk-21-marker")
                            );

            List<MavenProfileDefinition> profiles =
                    new MavenProfileDiscovery()
                            .discover(pom, "negated-pom.xml");

            MavenBuildContext context =
                    new MavenBuildContext(
                            jdk,
                            null,
                            null,
                            null,
                            null,
                            Map.of("java.version", jdk),
                            tempDirectory,
                            Set.of(),
                            Set.of()
                    );

            boolean evaluatorActivated =
                    new MavenProfileActivationEvaluator()
                            .evaluate(profiles, context)
                            .stream()
                            .anyMatch(profile ->
                                    profile.profileId()
                                            .equals("not-jdk-21-profile")
                            );

            assertEquals(
                    mavenActivated,
                    evaluatorActivated,
                    "Activation mismatch for JDK version: " + jdk
            );
        }
    }

    @Test
    void shouldMatchMavenForOsNameActivation() throws Exception {

        String pom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0"
                     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                     xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                     https://maven.apache.org/xsd/maven-4.0.0.xsd">

                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>profile-os-test</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>windows-profile</id>
                        <activation>
                            <os>
                                <name>Windows 11</name>
                            </os>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>windows-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                </profiles>
            </project>
            """;

        Path pomFile = tempDirectory.resolve("os-pom.xml");
        Files.writeString(pomFile, pom);

        Properties properties = new Properties();
        properties.setProperty("os.name", "Windows 11");
        properties.setProperty("os.arch", "amd64");
        properties.setProperty("os.version", "10.0");

        DefaultModelBuildingRequest request =
                new DefaultModelBuildingRequest();

        request.setPomFile(pomFile.toFile());
        request.setSystemProperties(properties);
        request.setValidationLevel(
                DefaultModelBuildingRequest.VALIDATION_LEVEL_MINIMAL
        );

        ModelBuildingResult result =
                new DefaultModelBuilderFactory()
                        .newInstance()
                        .build(request);

        boolean mavenActivated =
                result.getEffectiveModel()
                        .getDependencies()
                        .stream()
                        .anyMatch(dependency ->
                                dependency.getArtifactId()
                                        .equals("windows-marker")
                        );

        List<MavenProfileDefinition> profiles =
                new MavenProfileDiscovery()
                        .discover(pom, "os-pom.xml");

        MavenBuildContext context =
                new MavenBuildContext(
                        "21.0.8",
                        "Windows 11",
                        "windows",
                        "amd64",
                        "10.0",
                        Map.of(
                                "os.name", "Windows 11",
                                "os.arch", "amd64",
                                "os.version", "10.0"
                        ),
                        tempDirectory,
                        Set.of(),
                        Set.of()
                );

        boolean evaluatorActivated =
                new MavenProfileActivationEvaluator()
                        .evaluate(profiles, context)
                        .stream()
                        .anyMatch(profile ->
                                profile.profileId()
                                        .equals("windows-profile")
                        );

        assertEquals(
                mavenActivated,
                evaluatorActivated,
                "Our evaluator must match Maven's OS name activation"
        );
    }

    @Test
    void shouldMatchMavenForOsFamilyActivation() throws Exception {

        String pom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0"
                     xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                     xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                     https://maven.apache.org/xsd/maven-4.0.0.xsd">

                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>profile-os-family-test</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>windows-family-profile</id>
                        <activation>
                            <os>
                                <family>windows</family>
                            </os>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>windows-family-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                </profiles>
            </project>
            """;

        Path pomFile = tempDirectory.resolve("os-family-pom.xml");
        Files.writeString(pomFile, pom);

        Properties properties = new Properties();
        properties.setProperty("os.name", "Windows 11");
        properties.setProperty("os.arch", "amd64");
        properties.setProperty("os.version", "10.0");

        DefaultModelBuildingRequest request =
                new DefaultModelBuildingRequest();

        request.setPomFile(pomFile.toFile());
        request.setSystemProperties(properties);
        request.setValidationLevel(
                DefaultModelBuildingRequest.VALIDATION_LEVEL_MINIMAL
        );

        ModelBuildingResult result =
                new DefaultModelBuilderFactory()
                        .newInstance()
                        .build(request);

        boolean mavenActivated =
                result.getEffectiveModel()
                        .getDependencies()
                        .stream()
                        .anyMatch(dependency ->
                                dependency.getArtifactId()
                                        .equals("windows-family-marker")
                        );

        List<MavenProfileDefinition> profiles =
                new MavenProfileDiscovery()
                        .discover(pom, "os-family-pom.xml");

        MavenBuildContext context =
                new MavenBuildContext(
                        "21.0.8",
                        "Windows 11",
                        "windows",
                        "amd64",
                        "10.0",
                        Map.of(
                                "os.name", "Windows 11",
                                "os.arch", "amd64",
                                "os.version", "10.0"
                        ),
                        tempDirectory,
                        Set.of(),
                        Set.of()
                );

        boolean evaluatorActivated =
                new MavenProfileActivationEvaluator()
                        .evaluate(profiles, context)
                        .stream()
                        .anyMatch(profile ->
                                profile.profileId()
                                        .equals("windows-family-profile")
                        );

        assertEquals(
                mavenActivated,
                evaluatorActivated,
                "Our evaluator must match Maven's OS family activation"
        );
    }

    @Test
    void shouldMatchMavenForPropertyValueAndNegatedPropertyActivation() throws Exception {
        String pom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>profile-prop-parity-test</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>env-prod</id>
                        <activation>
                            <property>
                                <name>env</name>
                                <value>prod</value>
                            </property>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>env-prod-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                    <profile>
                        <id>env-not-prod</id>
                        <activation>
                            <property>
                                <name>env</name>
                                <value>!prod</value>
                            </property>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>env-not-prod-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                    <profile>
                        <id>no-skip-flag</id>
                        <activation>
                            <property>
                                <name>!skipCustom</name>
                            </property>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>no-skip-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                </profiles>
            </project>
            """;

        Path pomFile = tempDirectory.resolve("prop-parity-pom.xml");
        Files.writeString(pomFile, pom);

        List<MavenProfileDefinition> profiles =
                new MavenProfileDiscovery().discover(pom, "prop-parity-pom.xml");

        List<Map<String, String>> propertyCases = List.of(
                Map.of(),
                Map.of("env", "prod"),
                Map.of("env", "staging"),
                Map.of("skipCustom", "true")
        );

        for (Map<String, String> userProps : propertyCases) {
            Properties mavenUserProps = new Properties();
            mavenUserProps.putAll(userProps);

            DefaultModelBuildingRequest request = new DefaultModelBuildingRequest();
            request.setPomFile(pomFile.toFile());
            request.setSystemProperties(new Properties());
            request.setUserProperties(mavenUserProps);
            request.setValidationLevel(DefaultModelBuildingRequest.VALIDATION_LEVEL_MINIMAL);

            ModelBuildingResult result = new DefaultModelBuilderFactory().newInstance().build(request);
            Set<String> mavenMarkers = result.getEffectiveModel().getDependencies().stream()
                    .map(org.apache.maven.model.Dependency::getArtifactId)
                    .collect(java.util.stream.Collectors.toSet());

            MavenBuildContext context = new MavenBuildContext(
                    "21",
                    null,
                    null,
                    null,
                    null,
                    Map.of(),
                    userProps,
                    tempDirectory,
                    Set.of(),
                    Set.of()
            );

            Set<String> evaluatedIds = new MavenProfileActivationEvaluator()
                    .evaluate(profiles, context).stream()
                    .map(MavenProfileDefinition::profileId)
                    .collect(java.util.stream.Collectors.toSet());

            assertEquals(mavenMarkers.contains("env-prod-marker"), evaluatedIds.contains("env-prod"),
                    "Mismatch for env-prod with props=" + userProps);
            assertEquals(mavenMarkers.contains("env-not-prod-marker"), evaluatedIds.contains("env-not-prod"),
                    "Mismatch for env-not-prod with props=" + userProps);
            assertEquals(mavenMarkers.contains("no-skip-marker"), evaluatedIds.contains("no-skip-flag"),
                    "Mismatch for no-skip-flag with props=" + userProps);
        }
    }

    @Test
    void shouldMatchMavenForOsArchAndVersionAndFileActivation() throws Exception {
        Files.writeString(tempDirectory.resolve("exists.flag"), "ok");

        String pom = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.example</groupId>
                <artifactId>os-arch-file-parity</artifactId>
                <version>1.0.0</version>

                <profiles>
                    <profile>
                        <id>arm64-mac</id>
                        <activation>
                            <os>
                                <family>mac</family>
                                <arch>aarch64</arch>
                                <version>14.5</version>
                            </os>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>arm64-mac-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                    <profile>
                        <id>file-exists-prof</id>
                        <activation>
                            <file>
                                <exists>exists.flag</exists>
                            </file>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>file-exists-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                    <profile>
                        <id>file-missing-prof</id>
                        <activation>
                            <file>
                                <missing>absent.flag</missing>
                            </file>
                        </activation>
                        <dependencies>
                            <dependency>
                                <groupId>com.example</groupId>
                                <artifactId>file-missing-marker</artifactId>
                                <version>1.0.0</version>
                            </dependency>
                        </dependencies>
                    </profile>
                </profiles>
            </project>
            """;

        Path pomFile = tempDirectory.resolve("os-arch-file-pom.xml");
        Files.writeString(pomFile, pom);

        Properties sysProps = new Properties();
        sysProps.setProperty("os.name", "Mac OS X");
        sysProps.setProperty("os.arch", "aarch64");
        sysProps.setProperty("os.version", "14.5");

        DefaultModelBuildingRequest request = new DefaultModelBuildingRequest();
        request.setPomFile(pomFile.toFile());
        request.setSystemProperties(sysProps);
        request.setValidationLevel(DefaultModelBuildingRequest.VALIDATION_LEVEL_MINIMAL);

        ModelBuildingResult result = new DefaultModelBuilderFactory().newInstance().build(request);
        Set<String> mavenMarkers = result.getEffectiveModel().getDependencies().stream()
                .map(org.apache.maven.model.Dependency::getArtifactId)
                .collect(java.util.stream.Collectors.toSet());

        List<MavenProfileDefinition> profiles =
                new MavenProfileDiscovery().discover(pom, "os-arch-file-pom.xml");

        MavenBuildContext context = new MavenBuildContext(
                "21",
                "Mac OS X",
                "mac",
                "aarch64",
                "14.5",
                Map.of(
                        "os.name", "Mac OS X",
                        "os.arch", "aarch64",
                        "os.version", "14.5"
                ),
                tempDirectory,
                Set.of(),
                Set.of()
        );

        Set<String> evaluatedIds = new MavenProfileActivationEvaluator()
                .evaluate(profiles, context).stream()
                .map(MavenProfileDefinition::profileId)
                .collect(java.util.stream.Collectors.toSet());

        assertEquals(mavenMarkers.contains("arm64-mac-marker"), evaluatedIds.contains("arm64-mac"));
        assertEquals(mavenMarkers.contains("file-exists-marker"), evaluatedIds.contains("file-exists-prof"));
        assertEquals(mavenMarkers.contains("file-missing-marker"), evaluatedIds.contains("file-missing-prof"));
    }

}
