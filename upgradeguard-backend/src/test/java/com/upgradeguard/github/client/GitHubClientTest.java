package com.upgradeguard.github.client;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GitHubClientTest {

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void shouldOmitAuthorizationHeaderWhenTokenIsBlank() throws Exception {
        AtomicReference<String> authHeader = new AtomicReference<>();
        server.createContext("/repos/spring-projects/spring-petclinic", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = """
                    {"id":1163765,"name":"spring-petclinic","full_name":"spring-projects/spring-petclinic","default_branch":"main","private":false}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        GitHubClient client = new GitHubClient(JsonMapper.builder().build(), "", baseUrl, baseUrl);
        var repo = client.getRepository("spring-projects", "spring-petclinic");
        assertNull(authHeader.get());
        assertEquals(1163765L, repo.id());
    }

    @Test
    void shouldRequestRepositoryScopedInstallationTokenAndHandleRateLimit() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        server.createContext("/app/installations/99/access_tokens", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = """
                    {"token":"ghs_scoped_token","expires_at":"2026-12-28T23:00:00Z"}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        server.createContext("/repos/org/private-repo", exchange -> {
            exchange.getResponseHeaders().add("X-RateLimit-Remaining", "0");
            exchange.getResponseHeaders().add("X-RateLimit-Reset", "1798490000");
            exchange.getResponseHeaders().add("Retry-After", "60");
            byte[] body = "{\"message\":\"rate limit exceeded\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(429, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        GitHubClient client = new GitHubClient(JsonMapper.builder().build(), "", baseUrl, baseUrl);
        var tokenPayload = client.createScopedInstallationToken("app.jwt.token", 99L, "private-repo");
        assertEquals("ghs_scoped_token", tokenPayload.token());
        assertTrue(capturedBody.get().contains("\"private-repo\""));
        assertTrue(capturedBody.get().contains("\"contents\":\"read\""));

        assertThrows(GitHubRateLimitException.class,
                () -> client.getRepositoryWithToken("org", "private-repo", "ghs_scoped_token"));
    }
}
