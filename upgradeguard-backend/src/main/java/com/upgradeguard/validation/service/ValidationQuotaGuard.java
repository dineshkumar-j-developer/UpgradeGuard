package com.upgradeguard.validation.service;

import com.upgradeguard.dependency.dto.BuildFileInput;
import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.dto.ValidationResourceLimits;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Enforces hard server-side numeric bounds on validation resource limits and
 * request payloads to prevent resource exhaustion (UG-SEC-004).
 */
@Component
public class ValidationQuotaGuard {

    private static final Pattern MEMORY_PATTERN = Pattern.compile("^([0-9]+)([bkmgBKMG]?)$");

    private final double minCpus;
    private final double maxCpus;
    private final long minMemoryBytes;
    private final long maxMemoryBytes;
    private final int maxPidsLimit;
    private final int maxTimeoutSeconds;
    private final int maxBuildFiles;
    private final long maxSingleBuildFileBytes;
    private final long maxTotalBuildFileBytes;
    private final int maxUpgradeProposals;
    private final int maxUserProperties;
    private final int maxProfiles;
    private final int maxContexts;

    public ValidationQuotaGuard() {
        this(0.25, 4.0, 64L * 1024 * 1024, 4L * 1024 * 1024 * 1024,
                1024, 900, 128, 2L * 1024 * 1024, 16L * 1024 * 1024,
                50, 32, 32, 32);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ValidationQuotaGuard(
            @Value("${upgradeguard.validation.limits.min-cpus:0.25}") double minCpus,
            @Value("${upgradeguard.validation.limits.max-cpus:4.0}") double maxCpus,
            @Value("${upgradeguard.validation.limits.min-memory-bytes:67108864}") long minMemoryBytes,
            @Value("${upgradeguard.validation.limits.max-memory-bytes:4294967296}") long maxMemoryBytes,
            @Value("${upgradeguard.validation.limits.max-pids:1024}") int maxPidsLimit,
            @Value("${upgradeguard.validation.limits.max-timeout-seconds:900}") int maxTimeoutSeconds,
            @Value("${upgradeguard.validation.limits.max-build-files:128}") int maxBuildFiles,
            @Value("${upgradeguard.validation.limits.max-single-build-file-bytes:2097152}") long maxSingleBuildFileBytes,
            @Value("${upgradeguard.validation.limits.max-total-build-file-bytes:16777216}") long maxTotalBuildFileBytes,
            @Value("${upgradeguard.validation.limits.max-upgrade-proposals:50}") int maxUpgradeProposals,
            @Value("${upgradeguard.validation.limits.max-user-properties:32}") int maxUserProperties,
            @Value("${upgradeguard.validation.limits.max-profiles:32}") int maxProfiles,
            @Value("${upgradeguard.validation.limits.max-contexts:32}") int maxContexts
    ) {
        this.minCpus = minCpus;
        this.maxCpus = maxCpus;
        this.minMemoryBytes = minMemoryBytes;
        this.maxMemoryBytes = maxMemoryBytes;
        this.maxPidsLimit = maxPidsLimit;
        this.maxTimeoutSeconds = maxTimeoutSeconds;
        this.maxBuildFiles = maxBuildFiles;
        this.maxSingleBuildFileBytes = maxSingleBuildFileBytes;
        this.maxTotalBuildFileBytes = maxTotalBuildFileBytes;
        this.maxUpgradeProposals = maxUpgradeProposals;
        this.maxUserProperties = maxUserProperties;
        this.maxProfiles = maxProfiles;
        this.maxContexts = maxContexts;
    }

    public void validateRequest(ValidationRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }
        if (request.upgrades() == null || request.upgrades().isEmpty()) {
            throw new IllegalArgumentException("At least one upgrade proposal is required.");
        }
        if (request.upgrades().size() > maxUpgradeProposals) {
            throw new IllegalArgumentException(
                    "Too many upgrade proposals (" + request.upgrades().size() + "); maximum is " + maxUpgradeProposals + "."
            );
        }
        if (request.buildFiles() != null) {
            if (request.buildFiles().size() > maxBuildFiles) {
                throw new IllegalArgumentException(
                        "Too many build files (" + request.buildFiles().size() + "); maximum is " + maxBuildFiles + "."
                );
            }
            long totalBytes = 0L;
            for (BuildFileInput file : request.buildFiles()) {
                if (file == null || file.content() == null) {
                    continue;
                }
                long fileBytes = file.content().getBytes(StandardCharsets.UTF_8).length;
                if (fileBytes > maxSingleBuildFileBytes) {
                    throw new IllegalArgumentException(
                            "Build file exceeds maximum allowed size of " + maxSingleBuildFileBytes + " bytes."
                    );
                }
                totalBytes += fileBytes;
                if (totalBytes > maxTotalBuildFileBytes) {
                    throw new IllegalArgumentException(
                            "Aggregate build files exceed maximum allowed size of " + maxTotalBuildFileBytes + " bytes."
                    );
                }
            }
        }
        if (request.userProperties() != null && request.userProperties().size() > maxUserProperties) {
            throw new IllegalArgumentException(
                    "Too many userProperties (" + request.userProperties().size() + "); maximum is " + maxUserProperties + "."
            );
        }
        int activeCount = request.explicitlyActiveProfiles() == null ? 0 : request.explicitlyActiveProfiles().size();
        int inactiveCount = request.explicitlyInactiveProfiles() == null ? 0 : request.explicitlyInactiveProfiles().size();
        if (activeCount + inactiveCount > maxProfiles) {
            throw new IllegalArgumentException(
                    "Too many profiles (" + (activeCount + inactiveCount) + "); maximum is " + maxProfiles + "."
            );
        }
        if (request.maxContexts() != null && request.maxContexts() > maxContexts) {
            throw new IllegalArgumentException(
                    "maxContexts (" + request.maxContexts() + ") exceeds server limit of " + maxContexts + "."
            );
        }
        if (request.limits() != null) {
            validateLimits(request.limits());
        }
    }

    public void validateLimits(ValidationResourceLimits limits) {
        if (limits == null) {
            return;
        }
        if (limits.cpus() != null && !limits.cpus().isBlank()) {
            double cpus = parseCpus(limits.cpus().trim());
            if (cpus < minCpus || cpus > maxCpus) {
                throw new IllegalArgumentException(
                        "cpus must be between " + minCpus + " and " + maxCpus + " (got " + limits.cpus() + ")."
                );
            }
        }
        if (limits.memory() != null && !limits.memory().isBlank()) {
            long bytes = parseMemoryBytes(limits.memory().trim());
            if (bytes < minMemoryBytes || bytes > maxMemoryBytes) {
                throw new IllegalArgumentException(
                        "memory must be between " + (minMemoryBytes / (1024 * 1024)) + "m and "
                                + (maxMemoryBytes / (1024 * 1024)) + "m (got " + limits.memory() + ")."
                );
            }
        }
        if (limits.pidsLimit() != null && (limits.pidsLimit() < 32 || limits.pidsLimit() > maxPidsLimit)) {
            throw new IllegalArgumentException(
                    "pidsLimit must be between 32 and " + maxPidsLimit + " (got " + limits.pidsLimit() + ")."
            );
        }
        if (limits.timeoutSeconds() != null && (limits.timeoutSeconds() < 5 || limits.timeoutSeconds() > maxTimeoutSeconds)) {
            throw new IllegalArgumentException(
                    "timeoutSeconds must be between 5 and " + maxTimeoutSeconds + " (got " + limits.timeoutSeconds() + ")."
            );
        }
    }

    public static double parseCpus(String value) {
        try {
            double parsed = Double.parseDouble(value);
            if (!Double.isFinite(parsed) || parsed <= 0) {
                throw new IllegalArgumentException("Invalid cpus value: " + value);
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid cpus value: " + value);
        }
    }

    public static long parseMemoryBytes(String value) {
        Matcher matcher = MEMORY_PATTERN.matcher(value);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid memory value: " + value);
        }
        long amount;
        try {
            amount = Long.parseLong(matcher.group(1));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid memory value: " + value);
        }
        String suffix = matcher.group(2).toLowerCase(Locale.ROOT);
        long multiplier = switch (suffix) {
            case "k" -> 1024L;
            case "m" -> 1024L * 1024L;
            case "g" -> 1024L * 1024L * 1024L;
            default -> 1L;
        };
        try {
            return Math.multiplyExact(amount, multiplier);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Memory value overflows supported range: " + value);
        }
    }
}
