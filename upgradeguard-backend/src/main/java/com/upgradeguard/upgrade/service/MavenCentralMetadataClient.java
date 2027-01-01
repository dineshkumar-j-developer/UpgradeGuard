package com.upgradeguard.upgrade.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Fetches and safely parses {@code maven-metadata.xml} from a Maven repository base URL
 * (defaults to Maven Central). Never follows redirects, limits payload size, and disables
 * external entity resolution to prevent XXE.
 */
@Component
public class MavenCentralMetadataClient implements MavenMetadataVersionSource {

    public static final String DEFAULT_CENTRAL_BASE_URL = "https://repo.maven.apache.org/maven2/";

    private static final int MAX_METADATA_BYTES = 2 * 1024 * 1024;
    private static final Pattern COORDINATE_PATTERN = Pattern.compile("[A-Za-z0-9_.-]+");

    private final String baseUrl;
    private final HttpClient httpClient;

    @Autowired
    public MavenCentralMetadataClient(
            @Value("${upgradeguard.maven.metadata-base-url:" + DEFAULT_CENTRAL_BASE_URL + "}") String baseUrl
    ) {
        this(baseUrl, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    }

    public MavenCentralMetadataClient(String baseUrl, HttpClient httpClient) {
        String normalized = (baseUrl == null || baseUrl.isBlank()) ? DEFAULT_CENTRAL_BASE_URL : baseUrl.trim();
        this.baseUrl = normalized.endsWith("/") ? normalized : normalized + "/";
        this.httpClient = httpClient;
    }

    @Override
    public MetadataLookupResult lookupVersions(String groupId, String artifactId) {
        if (!isValidCoordinate(groupId) || !isValidCoordinate(artifactId)) {
            return MetadataLookupResult.unavailable(
                    baseUrl,
                    "Invalid Maven coordinates for metadata lookup: " + groupId + ":" + artifactId
            );
        }

        String metadataUrl = baseUrl
                + groupId.replace('.', '/')
                + "/"
                + artifactId
                + "/maven-metadata.xml";

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(metadataUrl))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/xml, text/xml")
                    .GET()
                    .build();

            HttpResponse<InputStream> response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofInputStream()
            );

            try (InputStream body = response.body()) {
                int status = response.statusCode();
                if (status != 200) {
                    return MetadataLookupResult.unavailable(
                            metadataUrl,
                            "Metadata unavailable for " + groupId + ":" + artifactId + " (HTTP " + status + ")"
                    );
                }

                byte[] xmlBytes = readLimited(body);
                List<String> versions = parseMetadataXml(xmlBytes);
                if (versions.isEmpty()) {
                    return MetadataLookupResult.unavailable(
                            metadataUrl,
                            "Metadata contained no version entries for " + groupId + ":" + artifactId
                    );
                }
                return MetadataLookupResult.found(versions, metadataUrl);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return MetadataLookupResult.unavailable(
                    metadataUrl,
                    "Interrupted while fetching metadata for " + groupId + ":" + artifactId
            );
        } catch (SAXException | ParserConfigurationException e) {
            return MetadataLookupResult.unavailable(
                    metadataUrl,
                    "Invalid maven-metadata.xml for " + groupId + ":" + artifactId + ": " + e.getMessage()
            );
        } catch (IOException | RuntimeException e) {
            return MetadataLookupResult.unavailable(
                    metadataUrl,
                    "Failed to fetch metadata for " + groupId + ":" + artifactId + ": " + e.getMessage()
            );
        }
    }

    static List<String> parseMetadataXml(byte[] xmlBytes)
            throws ParserConfigurationException, IOException, SAXException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);

        DocumentBuilder builder = factory.newDocumentBuilder();
        Document document = builder.parse(new ByteArrayInputStream(xmlBytes));
        document.getDocumentElement().normalize();

        Set<String> versions = new LinkedHashSet<>();

        NodeList versionNodes = document.getElementsByTagName("version");
        for (int i = 0; i < versionNodes.getLength(); i++) {
            Node node = versionNodes.item(i);
            Node parent = node.getParentNode();
            if (parent != null && "versions".equals(parent.getNodeName())) {
                String text = node.getTextContent();
                if (text != null && !text.isBlank()) {
                    versions.add(text.trim());
                }
            }
        }

        NodeList releaseNodes = document.getElementsByTagName("release");
        for (int i = 0; i < releaseNodes.getLength(); i++) {
            Node node = releaseNodes.item(i);
            Node parent = node.getParentNode();
            if (parent != null && "versioning".equals(parent.getNodeName())) {
                String text = node.getTextContent();
                if (text != null && !text.isBlank()) {
                    versions.add(text.trim());
                }
            }
        }

        return new ArrayList<>(versions);
    }

    private static boolean isValidCoordinate(String value) {
        return value != null && !value.isBlank() && !value.contains("..") && COORDINATE_PATTERN.matcher(value).matches();
    }

    private static byte[] readLimited(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > MAX_METADATA_BYTES) {
                throw new IOException("maven-metadata.xml exceeds maximum allowed size of " + MAX_METADATA_BYTES + " bytes");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }
}
