
package com.upgradeguard.github.client;

import java.io.IOException;
import java.time.Instant;

public class GitHubRateLimitException extends IOException {

    private final Instant resetTime;
    private final long retryAfterSeconds;

    public GitHubRateLimitException(
            String message,
            Instant resetTime,
            long retryAfterSeconds
    ) {
        super(message);
        this.resetTime = resetTime;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Instant getResetTime() {
        return resetTime;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
