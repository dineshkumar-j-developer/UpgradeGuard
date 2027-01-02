package com.upgradeguard.identity.service;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Resolves the effective client IP address for rate limiting (UG-SEC-005).
 *
 * <p>Only trusts {@code X-Forwarded-For} when the immediate socket peer
 * ({@code request.getRemoteAddr()}) is explicitly listed in
 * {@code upgradeguard.auth.trusted-proxies}. Otherwise ignores forwarding
 * headers completely to prevent IP spoofing.
 */
@Component
public class ClientIpResolver {

    private final Set<String> trustedProxies;

    public ClientIpResolver(
            @Value("${upgradeguard.auth.trusted-proxies:}") String trustedProxiesCsv
    ) {
        if (trustedProxiesCsv == null || trustedProxiesCsv.isBlank()) {
            this.trustedProxies = Set.of();
        } else {
            this.trustedProxies = Arrays.stream(trustedProxiesCsv.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    public String resolveClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remoteAddr = normalize(request.getRemoteAddr());
        if (trustedProxies.isEmpty() || !trustedProxies.contains(remoteAddr)) {
            return remoteAddr;
        }
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String[] hops = xff.split(",");
            // Walk right-to-left skipping trusted proxies to find the first untrusted client IP.
            for (int i = hops.length - 1; i >= 0; i--) {
                String candidate = normalize(hops[i]);
                if (!candidate.equals("unknown") && !trustedProxies.contains(candidate)) {
                    return candidate;
                }
            }
        }
        return remoteAddr;
    }

    private String normalize(String ip) {
        if (ip == null) {
            return "unknown";
        }
        String trimmed = ip.trim();
        if (trimmed.isEmpty() || trimmed.length() > 64) {
            return "unknown";
        }
        return trimmed;
    }
}
