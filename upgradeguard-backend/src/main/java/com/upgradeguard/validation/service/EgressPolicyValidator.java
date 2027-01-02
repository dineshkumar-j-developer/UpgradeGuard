package com.upgradeguard.validation.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Controls outbound network egress policy for Docker Maven validation (UG-SEC-003).
 *
 * <p>Offline mode ({@code --network=none}) is the secure default. When online mode
 * is explicitly requested, unrestricted {@code --network=bridge} is rejected unless
 * an isolated egress network name and explicit destination allowlist are configured.
 *
 * <p>Provides SSRF/egress destination validation blocking loopback, RFC1918 private
 * ranges, CGNAT, link-local, cloud metadata ({@code 169.254.169.254}, {@code fd00:ec2::254}),
 * multicast, unspecified, and alternate IP representations (decimal, hex, octal, IPv4-mapped IPv6).
 */
@Component
public class EgressPolicyValidator {

    private final boolean allowOnlineValidation;
    private final String isolatedEgressNetwork;
    private final String egressProxyUrl;
    private final Set<String> allowedHosts;

    public EgressPolicyValidator(
            @Value("${upgradeguard.validation.allow-online:false}") boolean allowOnlineValidation,
            @Value("${upgradeguard.validation.egress-network:}") String isolatedEgressNetwork,
            @Value("${upgradeguard.validation.egress-proxy-url:}") String egressProxyUrl,
            @Value("${upgradeguard.validation.egress-allowed-hosts:repo.maven.apache.org,repo1.maven.org}")
            String allowedHostsCsv
    ) {
        this.allowOnlineValidation = allowOnlineValidation;
        this.isolatedEgressNetwork = isolatedEgressNetwork == null ? "" : isolatedEgressNetwork.trim();
        this.egressProxyUrl = egressProxyUrl == null ? "" : egressProxyUrl.trim();
        Set<String> hosts = new LinkedHashSet<>();
        if (allowedHostsCsv != null && !allowedHostsCsv.isBlank()) {
            Arrays.stream(allowedHostsCsv.split(","))
                    .map(String::trim)
                    .map(s -> s.toLowerCase(Locale.ROOT))
                    .filter(s -> !s.isBlank())
                    .forEach(hosts::add);
        }
        this.allowedHosts = Set.copyOf(hosts);
    }

    public boolean isOnlineValidationAllowed() {
        return allowOnlineValidation && !isolatedEgressNetwork.isBlank();
    }

    /**
     * Resolves the Docker {@code --network} mode for a validation container.
     * Throws {@link IllegalArgumentException} if online mode is requested without
     * an isolated egress network configured.
     */
    public String resolveDockerNetworkMode(boolean allowNetworkRequested) {
        if (!allowNetworkRequested) {
            return "none";
        }
        if (!allowOnlineValidation || isolatedEgressNetwork.isBlank()) {
            throw new IllegalArgumentException(
                    "Online validation is disabled: an isolated egress network must be configured "
                            + "(upgradeguard.validation.allow-online=true and upgradeguard.validation.egress-network)."
            );
        }
        if ("bridge".equalsIgnoreCase(isolatedEgressNetwork)
                || "host".equalsIgnoreCase(isolatedEgressNetwork)
                || "default".equalsIgnoreCase(isolatedEgressNetwork)) {
            throw new IllegalArgumentException(
                    "Unsafe egress network mode rejected: " + isolatedEgressNetwork
                            + ". Use a dedicated isolated egress Docker network."
            );
        }
        return isolatedEgressNetwork;
    }

    public String getEgressProxyUrl() {
        return egressProxyUrl;
    }

    public Set<String> getAllowedHosts() {
        return allowedHosts;
    }

    /**
     * Validates that a target destination URL is permitted by the egress allowlist
     * and does not resolve to loopback, RFC1918 private, link-local, cloud metadata,
     * multicast, unspecified, or CGNAT addresses.
     */
    public void validateDestinationUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("Destination URL must not be blank.");
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Malformed destination URL.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw new IllegalArgumentException("Unsupported destination scheme: " + scheme);
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Destination URL is missing host.");
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (normalizedHost.startsWith("[") && normalizedHost.endsWith("]")) {
            normalizedHost = normalizedHost.substring(1, normalizedHost.length() - 1);
        }
        if (isLiteralOrEncodedBlockedHost(normalizedHost)) {
            throw new IllegalArgumentException("Destination host is blocked by egress policy: " + normalizedHost);
        }
        if (!allowedHosts.contains(normalizedHost)) {
            throw new IllegalArgumentException("Destination host is not in egress allowlist: " + normalizedHost);
        }
        // Resolve DNS and check ALL returned records (mitigates DNS rebinding / dual-record attacks).
        InetAddress[] resolved;
        try {
            resolved = InetAddress.getAllByName(normalizedHost);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Unable to resolve destination host: " + normalizedHost);
        }
        if (resolved.length == 0) {
            throw new IllegalArgumentException("Destination host resolved to no addresses: " + normalizedHost);
        }
        for (InetAddress addr : resolved) {
            if (isBlockedAddress(addr)) {
                throw new IllegalArgumentException(
                        "Destination host resolved to a forbidden address range: " + normalizedHost
                );
            }
        }
    }

    public boolean isBlockedAddress(InetAddress address) {
        if (address == null) {
            return true;
        }
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return isBlockedIpv4(bytes);
        }
        if (bytes.length == 16 && address instanceof Inet6Address) {
            // Check IPv4-mapped IPv6 (::ffff:a.b.c.d)
            if (isIpv4Mapped(bytes)) {
                return isBlockedIpv4(Arrays.copyOfRange(bytes, 12, 16));
            }
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            // Unique local fc00::/7 (includes AWS IPv6 metadata fd00:ec2::254)
            if ((first & 0xFE) == 0xFC) {
                return true;
            }
            // Link-local fe80::/10
            if (first == 0xFE && (second & 0xC0) == 0x80) {
                return true;
            }
            // Discard-only / documentation / benchmark
            if (first == 0x01 && second == 0x00) {
                return true;
            }
        }
        return false;
    }

    private boolean isBlockedIpv4(byte[] b) {
        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;
        // 0.0.0.0/8 (this network)
        if (b0 == 0) {
            return true;
        }
        // 10.0.0.0/8 (RFC1918)
        if (b0 == 10) {
            return true;
        }
        // 100.64.0.0/10 (CGNAT)
        if (b0 == 100 && b1 >= 64 && b1 <= 127) {
            return true;
        }
        // 127.0.0.0/8 (loopback)
        if (b0 == 127) {
            return true;
        }
        // 169.254.0.0/16 (link-local & cloud metadata 169.254.169.254)
        if (b0 == 169 && b1 == 254) {
            return true;
        }
        // 172.16.0.0/12 (RFC1918)
        if (b0 == 172 && b1 >= 16 && b1 <= 31) {
            return true;
        }
        // 192.168.0.0/16 (RFC1918)
        if (b0 == 192 && b1 == 168) {
            return true;
        }
        // 198.18.0.0/15 (benchmarking)
        if (b0 == 198 && (b1 == 18 || b1 == 19)) {
            return true;
        }
        // 224.0.0.0/4 multicast & 240.0.0.0/4 reserved
        return b0 >= 224;
    }

    private boolean isIpv4Mapped(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF;
    }

    private boolean isLiteralOrEncodedBlockedHost(String host) {
        if ("localhost".equals(host)
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".internal")
                || "metadata.google.internal".equals(host)
                || host.startsWith("0x")
                || host.matches("^[0-9]+$")) {
            return true;
        }
        // Reject octal / hex dotted IPv4 forms (e.g. 0177.0.0.1, 0x7f.0.0.1)
        if (host.matches("^(0[0-7]+|0x[0-9a-f]+|[0-9]+)(\\.(0[0-7]+|0x[0-9a-f]+|[0-9]+)){1,3}$")) {
            String[] parts = host.split("\\.");
            for (String p : parts) {
                if (p.startsWith("0x") || (p.length() > 1 && p.startsWith("0"))) {
                    return true;
                }
            }
            if (parts.length < 4) {
                return true;
            }
        }
        return false;
    }
}
