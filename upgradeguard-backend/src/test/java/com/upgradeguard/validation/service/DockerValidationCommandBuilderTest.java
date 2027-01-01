package com.upgradeguard.validation.service;

import com.upgradeguard.validation.dto.ValidationResourceLimits;
import com.upgradeguard.validation.dto.ValidationStage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DockerValidationCommandBuilderTest {

    @TempDir
    Path tempDir;

    private final DockerValidationCommandBuilder builder = new DockerValidationCommandBuilder();

    @Test
    void shouldBuildHardenedNonRootCommandWithoutDockerSocketOrHostNetworking() {
        List<String> cmd = builder.buildCommand(
                "upgradeguard-val-test-1",
                "17",
                tempDir.resolve("snap"),
                tempDir.resolve("work"),
                tempDir.resolve("m2"),
                Set.of("ci"),
                Set.of("default"),
                Map.of("env", "prod"),
                List.of(ValidationStage.DEPENDENCY_RESOLUTION, ValidationStage.COMPILE, ValidationStage.TEST),
                new ValidationResourceLimits("1.5", "512m", 128, 120, false)
        );

        String joined = String.join(" ", cmd);
        assertTrue(cmd.contains("--rm"));
        assertTrue(cmd.contains("65534:65534"));
        assertTrue(cmd.contains("--cap-drop=ALL"));
        assertTrue(cmd.contains("--security-opt=no-new-privileges"));
        assertTrue(cmd.contains("--read-only"));
        assertTrue(cmd.contains("--tmpfs"));
        assertTrue(cmd.contains("/tmp:rw,noexec,nosuid,size=256m"));
        assertTrue(cmd.contains("--ipc=none"));
        assertTrue(cmd.contains("--label"));
        assertTrue(cmd.contains("com.upgradeguard.managed=true"));
        assertTrue(cmd.contains("--cpus=1.5"));
        assertTrue(cmd.contains("--memory=512m"));
        assertTrue(cmd.contains("--memory-swap=512m"));
        assertTrue(cmd.contains("--pids-limit=128"));
        assertTrue(cmd.contains("--network=none"));
        assertFalse(joined.contains("docker.sock"));
        assertFalse(joined.contains("--privileged"));
        assertFalse(joined.contains("--network=host"));
        assertTrue(joined.contains("maven:3.9.9-eclipse-temurin-17"));
        assertTrue(joined.contains("-Pci,!default"));
        assertTrue(joined.contains("-Denv=prod"));
        assertTrue(joined.contains(":/snapshot:ro"));
        assertTrue(joined.contains(":/workspace:rw"));
        assertTrue(joined.contains("dependency:resolve test-compile test"));
    }

    @Test
    void shouldRejectUnsafeUserPropertyOrContainerName() {
        assertThrows(IllegalArgumentException.class, () -> builder.buildCommand(
                "bad;rm -rf /", "21", tempDir, tempDir, null,
                Set.of(), Set.of(), Map.of(), List.of(ValidationStage.COMPILE),
                ValidationResourceLimits.defaults(true)
        ));
        assertThrows(IllegalArgumentException.class, () -> builder.buildMavenCommandLine(
                false, false, Set.of(), Set.of(), Map.of("x", "a;cat /etc/passwd"),
                List.of(ValidationStage.COMPILE)
        ));
    }

    @Test
    void shouldRejectDockerSocketAndUnsafeHostMounts() {
        assertThrows(IllegalArgumentException.class, () -> builder.validateSafeMountPath(
                Path.of("/var/run/docker.sock"), "localRepo"
        ));
        assertThrows(IllegalArgumentException.class, () -> builder.validateSafeMountPath(
                Path.of("/etc"), "snapshot"
        ));
        assertThrows(IllegalArgumentException.class, () -> builder.validateSafeMountPath(
                Path.of("/"), "workspace"
        ));
        assertThrows(IllegalArgumentException.class, () -> builder.validateSafeMountPath(
                Path.of("/var/run/containerd.sock"), "localRepo"
        ));
    }
}
