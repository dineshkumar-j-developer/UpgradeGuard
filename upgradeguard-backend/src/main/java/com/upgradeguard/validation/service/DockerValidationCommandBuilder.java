package com.upgradeguard.validation.service;

import com.upgradeguard.validation.dto.ValidationResourceLimits;
import com.upgradeguard.validation.dto.ValidationStage;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Constructs hardened, non-root, resource-limited {@code docker run} commands for
 * isolated Maven validation. Never mounts the Docker socket, never uses host
 * networking, never runs privileged, and rejects unsafe profile/property inputs.
 */
@Component
public class DockerValidationCommandBuilder {

    private static final Pattern SAFE_TOKEN = Pattern.compile("[A-Za-z0-9._:/-]+");
    private static final Pattern SAFE_PROP_KEY = Pattern.compile("[A-Za-z0-9._-]+");
    private static final Pattern SAFE_PROP_VALUE = Pattern.compile("[A-Za-z0-9._:/+@=-]*");
    private static final Pattern SAFE_RESOURCE = Pattern.compile("[0-9]+(\\.[0-9]+)?[bkmgBKMG]?");

    public String selectImageForJdk(String jdkVersion) {
        if (jdkVersion == null || jdkVersion.isBlank()) {
            return "maven:3.9.9-eclipse-temurin-21";
        }
        String trimmed = jdkVersion.trim();
        if (trimmed.startsWith("17")) {
            return "maven:3.9.9-eclipse-temurin-17";
        }
        if (trimmed.startsWith("11")) {
            return "maven:3.9.9-eclipse-temurin-11";
        }
        return "maven:3.9.9-eclipse-temurin-21";
    }

    public List<String> buildCommand(
            String containerName,
            String jdkVersion,
            Path readOnlySnapshotDir,
            Path writableWorkDir,
            Path optionalLocalRepoDir,
            Set<String> activeProfiles,
            Set<String> inactiveProfiles,
            Map<String, String> userProperties,
            List<ValidationStage> stages,
            ValidationResourceLimits limits
    ) {
        validateSafeToken(containerName, "containerName");
        validateResource(limits.cpus(), "cpus");
        validateResource(limits.memory(), "memory");

        String networkMode = Boolean.TRUE.equals(limits.allowNetwork()) ? "bridge" : "none";
        String image = selectImageForJdk(jdkVersion);

        List<String> cmd = new ArrayList<>();
        cmd.add("docker");
        cmd.add("run");
        cmd.add("--rm");
        cmd.add("--name");
        cmd.add(containerName);
        // Security hardening: non-root, no privileged mode, no new privileges, dropped caps.
        cmd.add("--user");
        cmd.add("65534:65534");
        cmd.add("--cap-drop=ALL");
        cmd.add("--security-opt=no-new-privileges");
        // Resource limits.
        cmd.add("--cpus=" + limits.cpus());
        cmd.add("--memory=" + limits.memory());
        cmd.add("--pids-limit=" + limits.pidsLimit());
        // Controlled network access (never host networking).
        cmd.add("--network=" + networkMode);
        // Read-only original/staged snapshot + isolated writable workspace.
        cmd.add("-v");
        cmd.add(readOnlySnapshotDir.toAbsolutePath().normalize() + ":/snapshot:ro");
        cmd.add("-v");
        cmd.add(writableWorkDir.toAbsolutePath().normalize() + ":/workspace:rw");
        if (optionalLocalRepoDir != null) {
            cmd.add("-v");
            cmd.add(optionalLocalRepoDir.toAbsolutePath().normalize() + ":/m2repo:ro");
        }
        cmd.add("-w");
        cmd.add("/workspace");
        // Minimal clean environment with no secrets.
        cmd.add("-e");
        cmd.add("HOME=/tmp");
        cmd.add(image);

        // Copy read-only snapshot into writable workspace inside container, then run Maven.
        String mavenCommand = buildMavenCommandLine(
                optionalLocalRepoDir != null,
                Boolean.TRUE.equals(limits.allowNetwork()),
                activeProfiles,
                inactiveProfiles,
                userProperties,
                stages
        );
        cmd.add("sh");
        cmd.add("-c");
        cmd.add("cp -R /snapshot/. /workspace/ && exec " + mavenCommand);
        return List.copyOf(cmd);
    }

    public String buildMavenCommandLine(
            boolean hasMountedLocalRepo,
            boolean allowNetwork,
            Set<String> activeProfiles,
            Set<String> inactiveProfiles,
            Map<String, String> userProperties,
            List<ValidationStage> stages
    ) {
        List<String> mvn = new ArrayList<>();
        mvn.add("mvn");
        mvn.add("-B");
        mvn.add("-ntp");
        if (!allowNetwork) {
            mvn.add("-o");
        }
        if (hasMountedLocalRepo) {
            mvn.add("-Dmaven.repo.local=/m2repo");
        } else {
            mvn.add("-Dmaven.repo.local=/workspace/.m2/repository");
        }

        List<String> profileArgs = new ArrayList<>();
        if (activeProfiles != null) {
            for (String p : new TreeSet<>(activeProfiles)) {
                if (p != null && !p.isBlank()) {
                    validateSafeToken(p, "activeProfile");
                    profileArgs.add(p);
                }
            }
        }
        if (inactiveProfiles != null) {
            for (String p : new TreeSet<>(inactiveProfiles)) {
                if (p != null && !p.isBlank()) {
                    validateSafeToken(p, "inactiveProfile");
                    profileArgs.add("!" + p);
                }
            }
        }
        if (!profileArgs.isEmpty()) {
            mvn.add("-P" + String.join(",", profileArgs));
        }

        if (userProperties != null) {
            for (Map.Entry<String, String> entry : userProperties.entrySet()) {
                String k = entry.getKey();
                String v = entry.getValue();
                if (k == null || k.isBlank() || v == null) {
                    continue;
                }
                if (!SAFE_PROP_KEY.matcher(k).matches() || !SAFE_PROP_VALUE.matcher(v).matches()) {
                    throw new IllegalArgumentException(
                            "Unsafe Maven user property rejected for containerized validation: " + k
                    );
                }
                mvn.add("-D" + k + "=" + v);
            }
        }

        List<ValidationStage> effectiveStages = (stages == null || stages.isEmpty())
                ? List.of(ValidationStage.DEPENDENCY_RESOLUTION, ValidationStage.COMPILE, ValidationStage.TEST, ValidationStage.PACKAGE)
                : stages;

        for (ValidationStage stage : effectiveStages) {
            switch (stage) {
                case DEPENDENCY_RESOLUTION -> mvn.add("dependency:resolve");
                case COMPILE -> mvn.add("test-compile");
                case TEST -> mvn.add("test");
                case PACKAGE -> mvn.add("package");
            }
        }

        return String.join(" ", mvn);
    }

    private void validateSafeToken(String value, String fieldName) {
        if (value == null || value.isBlank() || !SAFE_TOKEN.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid characters in " + fieldName + ": " + value);
        }
    }

    private void validateResource(String value, String fieldName) {
        if (value == null || value.isBlank() || !SAFE_RESOURCE.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid resource limit for " + fieldName + ": " + value);
        }
    }
}
