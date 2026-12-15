
package com.upgradeguard.dependency.discovery;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class MavenPomParser {

    private static final Pattern PROPERTY_PATTERN =
            Pattern.compile("\\$\\{([^}]+)}");

    public List<DependencyDeclaration> parse(
            String xmlContent,
            String sourceFile
    ) throws IOException {

        List<DependencyDeclaration> dependencies = new ArrayList<>();

        try {
            DocumentBuilderFactory factory =
                    DocumentBuilderFactory.newInstance();

            factory.setNamespaceAware(true);

            factory.setFeature(
                    XMLConstants.FEATURE_SECURE_PROCESSING,
                    true
            );

            factory.setFeature(
                    "http://apache.org/xml/features/disallow-doctype-decl",
                    true
            );

            factory.setFeature(
                    "http://xml.org/sax/features/external-general-entities",
                    false
            );

            factory.setFeature(
                    "http://xml.org/sax/features/external-parameter-entities",
                    false
            );

            factory.setAttribute(
                    XMLConstants.ACCESS_EXTERNAL_DTD,
                    ""
            );

            factory.setAttribute(
                    XMLConstants.ACCESS_EXTERNAL_SCHEMA,
                    ""
            );

            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);

            DocumentBuilder builder = factory.newDocumentBuilder();

            Document document = builder.parse(
                    new InputSource(new StringReader(xmlContent))
            );

            Element root = document.getDocumentElement();


            String projectGroupId = getChildText(root, "groupId");
            String projectArtifactId = getChildText(root, "artifactId");
            String projectVersion = getChildText(root, "version");

            Map<String, String> properties = extractProperties(root);

            if (projectGroupId != null) {
                properties.put("project.groupId", projectGroupId);
                properties.put("pom.groupId", projectGroupId);
            }

            if (projectArtifactId != null) {
                properties.put("project.artifactId", projectArtifactId);
                properties.put("pom.artifactId", projectArtifactId);
            }

            if (projectVersion != null) {
                properties.put("project.version", projectVersion);
                properties.put("pom.version", projectVersion);
            }


            Map<String, String> managedVersions =
                    extractManagedVersions(root, properties);

            Element dependenciesElement =
                    getDirectChild(root, "dependencies");

            if (dependenciesElement == null) {
                return dependencies;
            }

            NodeList children = dependenciesElement.getChildNodes();

            for (int i = 0; i < children.getLength(); i++) {

                Node node = children.item(i);

                if (!(node instanceof Element dependencyElement)) {
                    continue;
                }

                if (!"dependency".equals(getElementName(dependencyElement))) {
                    continue;
                }

                String groupId =
                        getChildText(dependencyElement, "groupId");

                String artifactId =
                        getChildText(dependencyElement, "artifactId");

                String version =
                        getChildText(dependencyElement, "version");

                String scope =
                        getChildText(dependencyElement, "scope");

                String optional =
                        getChildText(dependencyElement, "optional");

                if (groupId == null || artifactId == null) {
                    continue;
                }

                groupId = resolveProperties(groupId, properties);
                artifactId = resolveProperties(artifactId, properties);
                version = resolveProperties(version, properties);
                scope = resolveProperties(scope, properties);

                if (version == null) {
                    version = managedVersions.get(
                            groupId + ":" + artifactId
                    );
                }

                dependencies.add(
                        new DependencyDeclaration(
                                groupId,
                                artifactId,
                                version,
                                scope == null ? "compile" : scope,
                                Boolean.parseBoolean(optional),
                                sourceFile,
                                "DIRECT"
                        )
                );
            }

            return dependencies;

        } catch (ParserConfigurationException | SAXException e) {

            throw new IOException(
                    "Unable to parse Maven POM: " + sourceFile,
                    e
            );
        }
    }

    private Map<String, String> extractProperties(Element root) {

        Map<String, String> properties = new HashMap<>();

        Element propertiesElement =
                getDirectChild(root, "properties");

        if (propertiesElement == null) {
            return properties;
        }

        NodeList children = propertiesElement.getChildNodes();

        for (int i = 0; i < children.getLength(); i++) {

            Node node = children.item(i);

            if (node instanceof Element element) {

                String propertyName = getElementName(element);
                String propertyValue = element.getTextContent().trim();

                if (!propertyValue.isEmpty()) {
                    properties.put(propertyName, propertyValue);
                }
            }
        }

        return properties;
    }

    private String resolveProperties(
            String value,
            Map<String, String> properties
    ) {

        if (value == null) {
            return null;
        }

        return resolveProperties(value, properties, new HashSet<>(), 0);
    }

    private String resolveProperties(
            String value,
            Map<String, String> properties,
            Set<String> resolving,
            int depth
    ) {

        if (value == null || depth >= 20) {
            return value;
        }

        Matcher matcher = PROPERTY_PATTERN.matcher(value);

        StringBuilder result = new StringBuilder();

        while (matcher.find()) {

            String propertyName = matcher.group(1);
            String replacement = properties.get(propertyName);

            if (replacement != null && resolving.add(propertyName)) {

                replacement = resolveProperties(
                        replacement,
                        properties,
                        resolving,
                        depth + 1
                );

                resolving.remove(propertyName);

                matcher.appendReplacement(
                        result,
                        Matcher.quoteReplacement(replacement)
                );

            } else {

                matcher.appendReplacement(
                        result,
                        Matcher.quoteReplacement(matcher.group())
                );
            }
        }

        matcher.appendTail(result);

        return result.toString();
    }

    private Element getDirectChild(
            Element parent,
            String childName
    ) {

        NodeList children = parent.getChildNodes();

        for (int i = 0; i < children.getLength(); i++) {

            Node node = children.item(i);

            if (node instanceof Element element
                    && childName.equals(getElementName(element))) {

                return element;
            }
        }

        return null;
    }

    private String getChildText(
            Element parent,
            String childName
    ) {

        Element child = getDirectChild(parent, childName);

        if (child == null) {
            return null;
        }

        String value = child.getTextContent().trim();

        return value.isEmpty() ? null : value;
    }

    private String getElementName(Element element) {

        String localName = element.getLocalName();

        return localName != null
                ? localName
                : element.getTagName();
    }

    private Map<String, String> extractManagedVersions(
            Element root,
            Map<String, String> properties
    ) {

        Map<String, String> managedVersions = new HashMap<>();

        Element dependencyManagement =
                getDirectChild(root, "dependencyManagement");

        if (dependencyManagement == null) {
            return managedVersions;
        }

        Element dependencies =
                getDirectChild(dependencyManagement, "dependencies");

        if (dependencies == null) {
            return managedVersions;
        }

        NodeList children = dependencies.getChildNodes();

        for (int i = 0; i < children.getLength(); i++) {

            Node node = children.item(i);

            if (!(node instanceof Element dependencyElement)) {
                continue;
            }

            if (!"dependency".equals(getElementName(dependencyElement))) {
                continue;
            }

            String groupId =
                    getChildText(dependencyElement, "groupId");

            String artifactId =
                    getChildText(dependencyElement, "artifactId");

            String version =
                    getChildText(dependencyElement, "version");

            if (groupId == null || artifactId == null || version == null) {
                continue;
            }

            groupId = resolveProperties(groupId, properties);
            artifactId = resolveProperties(artifactId, properties);
            version = resolveProperties(version, properties);

            managedVersions.put(
                    groupId + ":" + artifactId,
                    version
            );
        }

        return managedVersions;
    }
}
