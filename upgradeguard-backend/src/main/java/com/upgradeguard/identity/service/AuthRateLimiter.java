package com.upgradeguard.identity.service;

import com.upgradeguard.common.exception.RateLimitExceededException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded, TTL-evicting authentication rate limiter (UG-SEC-005).
 *
 * <p>Protects against unbounded key accumulation via:
 * <ul>
 *   <li>Hard key-cardinality cap ({@code maxKeys}).</li>
 *   <li>Atomic fixed-window counters with explicit TTL expiry.</li>
 *   <li>Independent periodic sweeping of expired keys regardless of key reuse.</li>
 *   <li>Pluggable {@link RateLimitStore} SPI for Redis/distributed multi-instance deployments.</li>
 *   <li>Configurable fail-closed outage policy ({@code failClosed}) when an external store throws.</li>
 * </ul>
 */
@Component
public class AuthRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(AuthRateLimiter.class);

    public interface RateLimitStore {
        boolean tryAcquire(String key, int maxAttempts, long windowSeconds, Instant now);
    }

    private final int maxAttempts;
    private final long windowSeconds;
    private final boolean failClosed;
    private final RateLimitStore store;

    public AuthRateLimiter(int maxAttempts, long windowSeconds) {
        this(maxAttempts, windowSeconds, 10_000, true, null);
    }

    @Autowired
    public AuthRateLimiter(
            @Value("${upgradeguard.auth.rate-limit-max-attempts:10}") int maxAttempts,
            @Value("${upgradeguard.auth.rate-limit-window-seconds:900}") long windowSeconds,
            @Value("${upgradeguard.auth.rate-limit-max-keys:10000}") int maxKeys,
            @Value("${upgradeguard.auth.rate-limit-fail-closed:true}") boolean failClosed,
            @Autowired(required = false) RateLimitStore externalStore
    ) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.failClosed = failClosed;
        this.store = externalStore != null
                ? externalStore
                : new BoundedInMemoryRateLimitStore(Math.max(16, maxKeys));
    }

    public void checkAllowed(String key) {
        checkAllowed(key, Instant.now());
    }

    public void checkAllowed(String key, Instant now) {
        String safeKey = normalizeKey(key);
        boolean allowed;
        try {
            allowed = store.tryAcquire(safeKey, maxAttempts, windowSeconds, now);
        } catch (RuntimeException ex) {
            log.error("Rate limiter store failure for key prefix={}: {}", prefixOf(safeKey), ex.getMessage());
            if (failClosed) {
                throw new RateLimitExceededException(
                        "Authentication rate limiting is temporarily unavailable. Please try again shortly.",
                        60
                );
            }
            return;
        }
        if (!allowed) {
            throw new RateLimitExceededException(
                    "Too many authentication attempts. Please try again later.",
                    windowSeconds
            );
        }
    }

    public int trackedKeyCount() {
        if (store instanceof BoundedInMemoryRateLimitStore bounded) {
            return bounded.size();
        }
        return -1;
    }

    public int evictExpired(Instant now) {
        if (store instanceof BoundedInMemoryRateLimitStore bounded) {
            return bounded.evictExpired(now);
        }
        return 0;
    }

    private String normalizeKey(String key) {
        if (key == null || key.isBlank()) {
            return "unknown";
        }
        String trimmed = key.trim();
        return trimmed.length() > 160 ? trimmed.substring(0, 160) : trimmed;
    }

    private String prefixOf(String key) {
        int idx = key.indexOf(':');
        return idx > 0 ? key.substring(0, idx) : "auth";
    }

    /**
     * Thread-safe, memory-bounded in-process rate-limit store with TTL sweeping.
     * Single-instance default; swap in a Redis-backed {@link RateLimitStore} bean
     * for horizontally scaled deployments.
     */
    static final class BoundedInMemoryRateLimitStore implements RateLimitStore {

        private static final int SWEEP_INTERVAL_OPS = 256;

        private final int maxKeys;
        private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();
        private final AtomicLong opsSinceSweep = new AtomicLong(0);

        BoundedInMemoryRateLimitStore(int maxKeys) {
            this.maxKeys = maxKeys;
        }

        @Override
        public boolean tryAcquire(String key, int maxAttempts, long windowSeconds, Instant now) {
            long nowEpoch = now.getEpochSecond();
            if (opsSinceSweep.incrementAndGet() % SWEEP_INTERVAL_OPS == 0) {
                evictExpired(now);
            }
            // Enforce hard key cardinality ceiling before admitting a brand-new key.
            if (!counters.containsKey(key) && counters.size() >= maxKeys) {
                evictExpired(now);
                if (!counters.containsKey(key) && counters.size() >= maxKeys) {
                    return false;
                }
            }
            WindowCounter counter = counters.compute(key, (k, existing) -> {
                if (existing == null || existing.expiresAtEpoch <= nowEpoch) {
                    WindowCounter fresh = new WindowCounter(nowEpoch + windowSeconds);
                    fresh.count.set(1);
                    return fresh;
                }
                existing.count.incrementAndGet();
                return existing;
            });
            return counter.count.get() <= maxAttempts;
        }

        int evictExpired(Instant now) {
            long nowEpoch = now.getEpochSecond();
            int removed = 0;
            Iterator<Map.Entry<String, WindowCounter>> it = counters.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, WindowCounter> entry = it.next();
                if (entry.getValue().expiresAtEpoch <= nowEpoch) {
                    if (counters.remove(entry.getKey(), entry.getValue())) {
                        removed++;
                    }
                }
            }
            return removed;
        }

        int size() {
            return counters.size();
        }

        private static final class WindowCounter {
            final long expiresAtEpoch;
            final AtomicInteger count = new AtomicInteger(0);

            WindowCounter(long expiresAtEpoch) {
                this.expiresAtEpoch = expiresAtEpoch;
            }
        }
    }
}
