package com.upgradeguard.github.client;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/**
 * Reads HTTP response bodies with a strict streaming byte cap so oversized or
 * hostile upstream responses cannot exhaust JVM heap memory (UG-SEC-009).
 */
public final class BoundedResponseReader {

    public record BoundedHttpResponse(
            int statusCode,
            HttpHeaders headers,
            String body,
            int byteLength
    ) {
    }

    private BoundedResponseReader() {
    }

    public static BoundedHttpResponse sendBounded(
            HttpClient httpClient,
            HttpRequest request,
            int maxBytes,
            String operation
    ) throws IOException, InterruptedException {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        HttpResponse<InputStream> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofInputStream()
        );
        try (InputStream in = response.body()) {
            // Fast-fail if Content-Length header already exceeds the budget.
            long contentLength = response.headers()
                    .firstValueAsLong("Content-Length")
                    .orElse(-1L);
            if (contentLength > maxBytes) {
                throw new IOException(
                        "GitHub API response exceeded max allowed size (" + maxBytes
                                + " bytes) during " + operation + "."
                );
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 8192));
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IOException(
                            "GitHub API response exceeded max allowed size (" + maxBytes
                                    + " bytes) during " + operation + "."
                    );
                }
                out.write(buffer, 0, read);
            }
            return new BoundedHttpResponse(
                    response.statusCode(),
                    response.headers(),
                    out.toString(StandardCharsets.UTF_8),
                    total
            );
        }
    }
}
