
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

}
