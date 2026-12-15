
package com.upgradeguard.github.exception;

import java.time.Instant;

public record GitHubRateLimitErrorResponse(
        String message,
        Instant resetTime,
        long retryAfterSeconds
) {
}
