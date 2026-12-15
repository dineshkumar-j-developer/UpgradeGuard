
package com.upgradeguard.github.exception;

import com.upgradeguard.github.client.GitHubRateLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Duration;
import java.time.Instant;

@RestControllerAdvice
public class GitHubExceptionHandler {

    @ExceptionHandler(GitHubRateLimitException.class)
    public ResponseEntity<GitHubRateLimitErrorResponse> handleRateLimit(
            GitHubRateLimitException exception
    ) {

        HttpHeaders headers = new HttpHeaders();

        long retrySeconds = exception.getRetryAfterSeconds();

        if (retrySeconds <= 0 && exception.getResetTime() != null) {
            retrySeconds = Math.max(
                    0,
                    Duration.between(
                            Instant.now(),
                            exception.getResetTime()
                    ).getSeconds()
            );
        }

        if (retrySeconds > 0) {
            headers.set(
                    "Retry-After",
                    String.valueOf(retrySeconds)
            );
        }

        GitHubRateLimitErrorResponse response =
                new GitHubRateLimitErrorResponse(
                        exception.getMessage(),
                        exception.getResetTime(),
                        retrySeconds
                );

        return new ResponseEntity<>(
                response,
                headers,
                HttpStatus.TOO_MANY_REQUESTS
        );
    }
}
