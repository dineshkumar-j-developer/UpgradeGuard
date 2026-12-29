package com.upgradeguard.identity.service;

import com.upgradeguard.common.exception.RateLimitExceededException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class AuthRateLimiter {

    private final int maxAttempts;
    private final long windowSeconds;
    private final ConcurrentMap<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public AuthRateLimiter(
            @Value("${upgradeguard.auth.rate-limit-max-attempts:10}") int maxAttempts,
            @Value("${upgradeguard.auth.rate-limit-window-seconds:900}") long windowSeconds
    ) {
        this.maxAttempts = maxAttempts;
        this.windowSeconds = windowSeconds;
    }

    public void checkAllowed(String key) {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(windowSeconds);
        Deque<Instant> queue = attempts.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (queue) {
            while (!queue.isEmpty() && queue.peekFirst().isBefore(cutoff)) {
                queue.pollFirst();
            }
            if (queue.size() >= maxAttempts) {
                throw new RateLimitExceededException(
                        "Too many authentication attempts. Please try again later.",
                        windowSeconds
                );
            }
            queue.addLast(now);
        }
    }
}
