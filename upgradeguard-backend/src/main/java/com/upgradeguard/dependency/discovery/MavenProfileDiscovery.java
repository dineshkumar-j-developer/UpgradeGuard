
package com.upgradeguard.dependency.discovery;

import org.apache.maven.model.Activation;
import org.apache.maven.model.ActivationFile;
import org.apache.maven.model.ActivationOS;
import org.apache.maven.model.ActivationProperty;
import org.apache.maven.model.Model;
import org.apache.maven.model.Profile;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.codehaus.plexus.util.xml.pull.XmlPullParserException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Component
public class MavenProfileDiscovery {

    public List<MavenProfileDefinition> discover(
            List<BuildFileContent> buildFiles
    ) throws IOException {

        List<MavenProfileDefinition> definitions =
                new ArrayList<>();

        for (BuildFileContent buildFile : buildFiles) {

            if (buildFile.buildTool() != BuildTool.MAVEN) {
                continue;
            }

            if (buildFile.filePath() == null || buildFile.filePath().isBlank()) {
                throw new IOException("Build file path cannot be empty");
            }

            Path relativePath;

            try {
                relativePath = Path.of(buildFile.filePath()).normalize();
            } catch (RuntimeException e) {
                throw new IOException(
                        "Invalid repository file path: " + buildFile.filePath(),
                        e
                );
            }

            if (relativePath.isAbsolute()
                    || relativePath.startsWith("..")
                    || relativePath.getFileName() == null) {
                throw new IOException(
                        "Invalid repository file path: " + buildFile.filePath()
                );
            }

            if (!relativePath.getFileName()
                    .toString().equals("pom.xml")) {
                continue;
            }

            definitions.addAll(
                    discover(
                            buildFile.content(),
                            buildFile.filePath()
                    )
            );
        }

        return List.copyOf(definitions);
    }

    public List<MavenProfileDefinition> discover(
            String xmlContent,
            String sourceFile
    ) throws IOException {

        Model model;

        try {
            MavenXpp3Reader reader = new MavenXpp3Reader();

            model = reader.read(
                    new StringReader(xmlContent)
            );

        } catch (XmlPullParserException e) {
            throw new IOException(
                    "Unable to parse Maven POM: " + sourceFile,
                    e
            );
        }

        List<MavenProfileDefinition> definitions =
                new ArrayList<>();

        for (Profile profile : model.getProfiles()) {


            if (profile.getId() == null || profile.getId().isBlank()) {
                throw new IOException(
                        "Maven profile has a missing or blank ID in: " + sourceFile
                );
            }
            Activation activation = profile.getActivation();


            if (activation == null) {

                definitions.add(
                        new MavenProfileDefinition(
                                sourceFile,
                                profile.getId(),
                                false,
                                false,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                false,
                                false,
                                null,
                                null
                        )
                );

                continue;
            }

            String jdk = activation.getJdk();

            ActivationOS os = activation.getOs();

            String osName = os == null ? null : os.getName();
            String osFamily = os == null ? null : os.getFamily();
            String osArch = os == null ? null : os.getArch();
            String osVersion = os == null ? null : os.getVersion();

            ActivationProperty property =
                    activation.getProperty();

            String propertyName =
                    property == null ? null : property.getName();

            String propertyValue =
                    property == null ? null : property.getValue();

            ActivationFile file = activation.getFile();

            String fileExists =
                    file == null ? null : file.getExists();

            String fileMissing =
                    file == null ? null : file.getMissing();
            boolean propertyNameNegated =
                    propertyName != null && propertyName.startsWith("!");

            boolean propertyValueNegated =
                    propertyValue != null && propertyValue.startsWith("!");
            definitions.add(
                    new MavenProfileDefinition(
                            sourceFile,
                            profile.getId(),
                            true,
                            activation.isActiveByDefault(),
                            jdk,
                            osName,
                            osFamily,
                            osArch,
                            osVersion,
                            propertyName,
                            propertyValue,
                            propertyNameNegated,
                            propertyValueNegated,
                            fileExists,
                            fileMissing
                    )
            );
        }

        return List.copyOf(definitions);
    }
}
