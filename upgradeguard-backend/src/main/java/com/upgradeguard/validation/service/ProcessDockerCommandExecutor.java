package com.upgradeguard.validation.service;

import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Executes isolated Docker CLI invocations with strict timeout enforcement,
 * bounded log capture, and guaranteed container cleanup.
 */
@Component
public class ProcessDockerCommandExecutor implements ContainerCommandExecutor {

    private static final int MAX_OUTPUT_BYTES = 256 * 1024;
    private static final List<String> ALLOWED_CLIENT_ENV = List.of(
            "PATH", "Path", "HOME", "USERPROFILE", "SYSTEMROOT", "SystemRoot",
            "TEMP", "TMP", "DOCKER_HOST", "DOCKER_CONFIG", "DOCKER_CONTEXT"
    );

    @Override
    public boolean isDockerAvailable() {
        try {
            Process process = new ProcessBuilder("docker", "version", "--format", "{{.Server.Version}}")
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    @Override
    public ExecutionOutcome execute(
            String containerName,
            List<String> command,
            long timeoutSeconds
    ) {
        long startNs = System.nanoTime();
        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);
            // Strip backend secrets (DB_PASSWORD, JWT_SIGNING_SECRET, GITHUB_TOKEN, etc.)
            // from the Docker CLI child process environment.
            scrubEnvironment(builder.environment());
            process = builder.start();
        } catch (IOException e) {
            return new ExecutionOutcome(
                    null,
                    "",
                    elapsedMs(startNs),
                    false,
                    false,
                    true,
                    DependencyContextGraphApiService.sanitize("Failed to start docker process: " + e.getMessage())
            );
        }

        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> readBounded(process.getInputStream(), captured), "docker-log-reader");
        reader.setDaemon(true);
        reader.start();

        boolean timedOut = false;
        boolean cancelled = false;
        Integer exitCode = null;
        String errorMessage = null;

        try {
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                timedOut = true;
                process.destroyForcibly();
                errorMessage = "Validation container exceeded timeout of " + timeoutSeconds + " seconds.";
            } else {
                exitCode = process.exitValue();
            }
        } catch (InterruptedException e) {
            cancelled = true;
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            errorMessage = "Validation execution was interrupted/cancelled.";
        } finally {
            try {
                reader.join(2000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }

        String sanitizedOutput = DependencyContextGraphApiService.sanitize(
                captured.toString(StandardCharsets.UTF_8)
        );
        return new ExecutionOutcome(
                exitCode,
                sanitizedOutput,
                elapsedMs(startNs),
                timedOut,
                cancelled,
                false,
                errorMessage
        );
    }

    @Override
    public boolean forceRemoveContainer(String containerName) {
        if (containerName == null || containerName.isBlank()) {
            return true;
        }
        try {
            Process process = new ProcessBuilder("docker", "rm", "-f", containerName)
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            return true;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    private void scrubEnvironment(java.util.Map<String, String> env) {
        java.util.Map<String, String> retained = new java.util.LinkedHashMap<>();
        for (String key : ALLOWED_CLIENT_ENV) {
            String value = env.get(key);
            if (value != null) {
                retained.put(key, value);
            }
        }
        env.clear();
        env.putAll(retained);
    }

    private void readBounded(InputStream input, ByteArrayOutputStream output) {
        byte[] buffer = new byte[4096];
        int total = 0;
        boolean truncated = false;
        try {
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (total < MAX_OUTPUT_BYTES) {
                    int toWrite = Math.min(read, MAX_OUTPUT_BYTES - total);
                    output.write(buffer, 0, toWrite);
                    total += toWrite;
                    if (toWrite < read) {
                        truncated = true;
                    }
                } else {
                    truncated = true;
                }
            }
            if (truncated) {
                output.write("\n[UpgradeGuard: validation output truncated at 256 KiB]\n"
                        .getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
            // Stream closed on termination.
        }
    }

    private long elapsedMs(long startNs) {
        return (System.nanoTime() - startNs) / 1_000_000;
    }
}
