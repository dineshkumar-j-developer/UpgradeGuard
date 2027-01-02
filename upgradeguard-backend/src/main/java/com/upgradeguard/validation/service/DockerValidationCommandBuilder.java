package com.upgradeguard.validation.service;

import com.upgradeguard.validation.dto.ValidationResourceLimits;
import com.upgradeguard.validation.dto.ValidationStage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
 * networking or unrestricted bridge networking, never runs privileged, and rejects
 * unsafe profile/property/resource/mount inputs.
 */
@Component
public class DockerValidationCommandBuilder {

    private static final Pattern SAFE_TOKEN = Pattern.compile("[A-Za-z0-9._:/-]+");
    private static final Pattern SAFE_PROP_KEY = Pattern.compile("[A-Za-z0-9._-]+");
    private static final Pattern SAFE_PROP_VALUE = Pattern.compile("[A-Za-z0-9._:/+@=-]*");
    private static final Pattern SAFE_RESOURCE = Pattern.compile("[0-9]+(\\.[0-9]+)?[bkmgBKMG]?");
    private static final Set<String> FORBIDDEN_MOUNT_SUBSTRINGS = Set.of(
            "docker.sock",
            "podman.sock",
            "containerd.sock",
            "crio.sock"
    );

    private final EgressPolicyValidator egressPolicyValidator;
    private final ValidationQuotaGuard quotaGuard;
    private final String seccompProfilePath;
    private final String appArmorProfile;
    private final String dockerRuntime;

    public DockerValidationCommandBuilder() {
        this(new EgressPolicyValidator(false, "", "", ""), new ValidationQuotaGuard(), "", "", "");
    }

    @Autowired
    public DockerValidationCommandBuilder(
            EgressPolicyValidator egressPolicyValidator,
            ValidationQuotaGuard quotaGuard,
            @Value("${upgradeguard.validation.seccomp-profile-path:}") String seccompProfilePath,
            @Value("${upgradeguard.validation.apparmor-profile:}") String appArmorProfile,
            @Value("${upgradeguard.validation.docker-runtime:}") String dockerRuntime
    ) {
        this.egressPolicyValidator = egressPolicyValidator;
        this.quotaGuard = quotaGuard;
        this.seccompProfilePath = seccompProfilePath == null ? "" : seccompProfilePath.trim();
        this.appArmorProfile = appArmorProfile == null ? "" : appArmorProfile.trim();
        this.dockerRuntime = dockerRuntime == null ? "" : dockerRuntime.trim();
    }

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
        quotaGuard.validateLimits(limits);
        validateSafeMountPath(readOnlySnapshotDir, "readOnlySnapshotDir");
        validateSafeMountPath(writableWorkDir, "writableWorkDir");
        if (optionalLocalRepoDir != null) {
            validateSafeMountPath(optionalLocalRepoDir, "optionalLocalRepoDir");
        }

        String networkMode = egressPolicyValidator.resolveDockerNetworkMode(Boolean.TRUE.equals(limits.allowNetwork()));
        String image = selectImageForJdk(jdkVersion);

        List<String> cmd = new ArrayList<>();
        cmd.add("docker");
        cmd.add("run");
        cmd.add("--rm");
        cmd.add("--name");
        cmd.add(containerName);
        if (!dockerRuntime.isBlank()) {
            validateSafeToken(dockerRuntime, "dockerRuntime");
            cmd.add("--runtime=" + dockerRuntime);
        }
        // Ownership/orphan-cleanup labels.
        cmd.add("--label");
        cmd.add("com.upgradeguard.managed=true");
        // Security hardening: non-root, no privileged mode, no new privileges, dropped caps, read-only rootfs.
        cmd.add("--user");
        cmd.add("65534:65534");
        cmd.add("--cap-drop=ALL");
        cmd.add("--security-opt=no-new-privileges");
        if (!seccompProfilePath.isBlank()) {
            validateSafeMountPath(Path.of(seccompProfilePath), "seccompProfilePath");
            cmd.add("--security-opt=seccomp=" + seccompProfilePath);
        }
        if (!appArmorProfile.isBlank()) {
            validateSafeToken(appArmorProfile, "appArmorProfile");
            cmd.add("--security-opt=apparmor=" + appArmorProfile);
        }
        cmd.add("--read-only");
        cmd.add("--tmpfs");
        cmd.add("/tmp:rw,noexec,nosuid,size=256m");
        cmd.add("--ipc=none");
        // Ulimits to reduce fork-bomb, descriptor exhaustion, and core-dump leakage.
        int effectivePids = limits.pidsLimit() == null ? 256 : limits.pidsLimit();
        cmd.add("--ulimit");
        cmd.add("core=0:0");
        cmd.add("--ulimit");
        cmd.add("nofile=1024:1024");
        cmd.add("--ulimit");
        cmd.add("nproc=" + effectivePids + ":" + effectivePids);
        // Resource limits (pin memory-swap to memory to prevent swap bypass).
        cmd.add("--cpus=" + limits.cpus());
        cmd.add("--memory=" + limits.memory());
        cmd.add("--memory-swap=" + limits.memory());
        cmd.add("--pids-limit=" + effectivePids);
        // Controlled network access (never host networking or raw bridge).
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
        if (Boolean.TRUE.equals(limits.allowNetwork()) && !egressPolicyValidator.getEgressProxyUrl().isBlank()) {
            String proxy = egressPolicyValidator.getEgressProxyUrl();
            cmd.add("-e");
            cmd.add("HTTP_PROXY=" + proxy);
            cmd.add("-e");
            cmd.add("HTTPS_PROXY=" + proxy);
            cmd.add("-e");
            cmd.add("NO_PROXY=");
        }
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

    public void validateSafeMountPath(Path path, String fieldName) {
        if (path == null) {
            throw new IllegalArgumentException("Mount path must not be null: " + fieldName);
        }
        String normalized = path.toAbsolutePath().normalize().toString();
        String lower = normalized.toLowerCase(java.util.Locale.ROOT).replace('\\', '/');
        for (String forbidden : FORBIDDEN_MOUNT_SUBSTRINGS) {
            if (lower.contains(forbidden)) {
                throw new IllegalArgumentException(
                        "Refusing unsafe container mount (" + forbidden + ") for " + fieldName
                );
            }
        }
        // Strip Windows drive letter (e.g. "c:/etc" -> "/etc") so root checks work cross-platform.
        String rootRelative = lower.matches("^[a-z]:/.*") ? lower.substring(2) : lower;
        if ("/".equals(rootRelative) || "/etc".equals(rootRelative) || rootRelative.startsWith("/etc/")
                || "/proc".equals(rootRelative) || rootRelative.startsWith("/proc/")
                || "/sys".equals(rootRelative) || rootRelative.startsWith("/sys/")
                || "/root".equals(rootRelative) || rootRelative.startsWith("/root/")
                || "/var/run".equals(rootRelative) || rootRelative.startsWith("/var/run/")
                || "/dev".equals(rootRelative) || rootRelative.startsWith("/dev/")
                || "/run".equals(rootRelative) || rootRelative.startsWith("/run/")) {
            throw new IllegalArgumentException(
                    "Refusing unsafe host directory mount for " + fieldName + ": " + normalized
            );
        }
    }
}
