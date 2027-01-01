package com.upgradeguard.upgrade.service;

import com.sun.net.httpserver.HttpServer;
import com.upgradeguard.upgrade.service.MavenMetadataVersionSource.MetadataLookupResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MavenCentralMetadataClientTest {

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldParseVersionsAndReleaseFromValidMetadata() {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <metadata>
                  <groupId>com.example</groupId>
                  <artifactId>demo-lib</artifactId>
                  <versioning>
                    <release>2.1.0</release>
                    <versions>
                      <version>1.0.0</version>
                      <version>2.0.0</version>
                      <version>2.1.0</version>
                    </versions>
                  </versioning>
                </metadata>
                """;
        respond("/com/example/demo-lib/maven-metadata.xml", 200, xml);

        MavenCentralMetadataClient client = new MavenCentralMetadataClient(baseUrl);
        MetadataLookupResult result = client.lookupVersions("com.example", "demo-lib");

        assertFalse(result.hasError());
        assertEquals(List.of("1.0.0", "2.0.0", "2.1.0"), result.versions());
        assertEquals(baseUrl + "com/example/demo-lib/maven-metadata.xml", result.metadataSource());
    }

    @Test
    void shouldReturnDiagnosticOnHttpNotFound() {
        respond("/com/example/missing/maven-metadata.xml", 404, "Not Found");

        MavenCentralMetadataClient client = new MavenCentralMetadataClient(baseUrl);
        MetadataLookupResult result = client.lookupVersions("com.example", "missing");

        assertTrue(result.hasError());
        assertTrue(result.versions().isEmpty());
        assertTrue(result.diagnostic().contains("HTTP 404"));
    }

    @Test
    void shouldReturnDiagnosticOnMalformedXml() {
        respond("/com/example/broken/maven-metadata.xml", 200, "<metadata><unclosed>");

        MavenCentralMetadataClient client = new MavenCentralMetadataClient(baseUrl);
        MetadataLookupResult result = client.lookupVersions("com.example", "broken");

        assertTrue(result.hasError());
        assertTrue(result.versions().isEmpty());
        assertTrue(result.diagnostic().contains("Invalid maven-metadata.xml"));
    }

    @Test
    void shouldRejectDoctypeDeclarationForXxeSafety() {
        String xxe = """
                <!DOCTYPE metadata [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
                <metadata><versioning><versions><version>&xxe;</version></versions></versioning></metadata>
                """;
        respond("/com/example/xxe/maven-metadata.xml", 200, xxe);

        MavenCentralMetadataClient client = new MavenCentralMetadataClient(baseUrl);
        MetadataLookupResult result = client.lookupVersions("com.example", "xxe");

        assertTrue(result.hasError());
        assertTrue(result.versions().isEmpty());
    }

    @Test
    void shouldRejectInvalidCoordinatesWithoutRequestingServer() {
        MavenCentralMetadataClient client = new MavenCentralMetadataClient(baseUrl);
        MetadataLookupResult traversal = client.lookupVersions("../evil", "lib");

        assertTrue(traversal.hasError());
        assertTrue(traversal.versions().isEmpty());
        assertTrue(traversal.diagnostic().contains("Invalid Maven coordinates"));
    }

    private void respond(String path, int status, String body) {
        server.createContext(path, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }
}
