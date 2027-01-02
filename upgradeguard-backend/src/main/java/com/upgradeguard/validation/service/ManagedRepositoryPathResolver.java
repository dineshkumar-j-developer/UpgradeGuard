package com.upgradeguard.validation.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Resolves opaque managed-repository identifiers strictly inside a dedicated
 * application-managed root directory using canonical real-path validation.
 *
 * <p>Rejects path traversal, absolute paths, drive prefixes, null bytes,
 * symlink targets, symlink escapes along any intermediate component, and
 * sensitive host paths (Docker sockets, {@code /etc}, {@code /proc}, {@code /sys},
 * {@code /root}, {@code /var/run}, {@code /dev}).
 */
@Component
public class ManagedRepositoryPathResolver {

    private static final Pattern SAFE_MANAGED_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$");
    private static final Set<String> FORBIDDEN_MOUNT_SUBSTRINGS = Set.of(
            "docker.sock",
            "podman.sock",
            "containerd.sock",
            "crio.sock"
    );

    private final Path managedRoot;

    public ManagedRepositoryPathResolver(
            @Value("${upgradeguard.validation.managed-repositories-root:${java.io.tmpdir}/upgradeguard-managed-repos}")
            String managedRootConfig
    ) {
        if (managedRootConfig == null || managedRootConfig.isBlank()) {
            throw new IllegalArgumentException("managed-repositories-root must not be blank.");
        }
        this.managedRoot = Path.of(managedRootConfig.trim()).toAbsolutePath().normalize();
    }

    public Path getManagedRoot() {
        return managedRoot;
    }

    /**
     * Resolves an opaque {@code managedRepositoryId} to a canonical, symlink-free
     * directory strictly contained inside {@link #getManagedRoot()}.
     *
     * @param managedRepositoryId opaque identifier (may be {@code null} or blank to indicate no mount)
     * @return canonical directory path, or {@code null} if {@code managedRepositoryId} is null/blank
     */
    public Path resolveManagedRepository(String managedRepositoryId) {
        if (managedRepositoryId == null || managedRepositoryId.isBlank()) {
            return null;
        }
        String trimmed = managedRepositoryId.trim();
        if (trimmed.indexOf('\0') >= 0
                || trimmed.contains("/")
                || trimmed.contains("\\")
                || trimmed.contains("..")
                || trimmed.contains(":")
                || !SAFE_MANAGED_ID.matcher(trimmed).matches()) {
            throw new IllegalArgumentException(
                    "Invalid managedRepositoryId: only opaque identifiers matching [A-Za-z0-9][A-Za-z0-9_-]{0,63} are allowed."
            );
        }

        if (!Files.exists(managedRoot, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException(
                    "Managed repository root is not configured or does not exist."
            );
        }
        if (Files.isSymbolicLink(managedRoot)) {
            throw new IllegalArgumentException(
                    "Refusing managed repository root because it is a symbolic link."
            );
        }

        final Path realRoot;
        try {
            realRoot = managedRoot.toRealPath();
        } catch (IOException e) {
            throw new IllegalArgumentException("Unable to canonicalize managed repository root.");
        }

        Path candidate = realRoot.resolve(trimmed);
        if (Files.isSymbolicLink(candidate)) {
            throw new IllegalArgumentException(
                    "Refusing symbolic link for managedRepositoryId: " + trimmed
            );
        }
        if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException(
                    "Managed repository not found: " + trimmed
            );
        }

        final Path realCandidate;
        try {
            realCandidate = candidate.toRealPath();
        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "Unable to canonicalize managed repository: " + trimmed
            );
        }

        if (!realCandidate.startsWith(realRoot) || realCandidate.equals(realRoot)) {
            throw new IllegalArgumentException(
                    "Managed repository path escapes configured root for id: " + trimmed
            );
        }
        if (!Files.isDirectory(realCandidate, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException(
                    "Managed repository is not a directory: " + trimmed
            );
        }
        rejectSensitiveHostPath(realCandidate, "managedRepositoryId");
        // Verify no symlink exists anywhere inside the resolved candidate directory relative to realRoot.
        rejectSymlinkedAncestors(realRoot, candidate);
        return realCandidate;
    }

    /**
     * Validates that an arbitrary path (e.g., an internally staged snapshot or workspace directory)
     * is not a sensitive host path and contains no symlink escape.
     */
    public void rejectSensitiveHostPath(Path path, String fieldName) {
        if (path == null) {
            throw new IllegalArgumentException("Mount path must not be null: " + fieldName);
        }
        String normalized = path.toAbsolutePath().normalize().toString();
        String lower = normalized.toLowerCase(Locale.ROOT).replace('\\', '/');
        for (String forbidden : FORBIDDEN_MOUNT_SUBSTRINGS) {
            if (lower.contains(forbidden)) {
                throw new IllegalArgumentException(
                        "Refusing unsafe container mount (" + forbidden + ") for " + fieldName
                );
            }
        }
        String rootRelative = lower.matches("^[a-z]:/.*") ? lower.substring(2) : lower;
        if ("/".equals(rootRelative)
                || "/etc".equals(rootRelative) || rootRelative.startsWith("/etc/")
                || "/proc".equals(rootRelative) || rootRelative.startsWith("/proc/")
                || "/sys".equals(rootRelative) || rootRelative.startsWith("/sys/")
                || "/root".equals(rootRelative) || rootRelative.startsWith("/root/")
                || "/var/run".equals(rootRelative) || rootRelative.startsWith("/var/run/")
                || "/dev".equals(rootRelative) || rootRelative.startsWith("/dev/")
                || "/run".equals(rootRelative) || rootRelative.startsWith("/run/")) {
            throw new IllegalArgumentException(
                    "Refusing unsafe host directory mount for " + fieldName
            );
        }
    }

    private void rejectSymlinkedAncestors(Path realRoot, Path candidate) {
        Path current = candidate;
        while (current != null && !current.equals(realRoot)) {
            if (Files.isSymbolicLink(current)) {
                throw new IllegalArgumentException(
                        "Refusing symbolic link component in managed repository path."
                );
            }
            current = current.getParent();
        }
    }
}
