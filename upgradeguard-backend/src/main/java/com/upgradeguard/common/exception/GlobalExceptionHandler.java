package com.upgradeguard.common.exception;

import com.upgradeguard.common.response.ErrorEnvelope;
import com.upgradeguard.common.response.ErrorEnvelope.ErrorDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.exception.AnalysisPersistenceException;
import com.upgradeguard.dependency.service.DependencyContextGraphApiService;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;


import java.util.List;
import java.util.regex.Pattern;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final Pattern TOKEN_PATTERN = Pattern.compile("(gh[pousr]_[A-Za-z0-9_]+|github_pat_[A-Za-z0-9_]+|Bearer\\s+[A-Za-z0-9._-]+)");
    private static final Pattern USERINFO_PATTERN = Pattern.compile("(https?://)([^/@\\s]+)@");

    public static String sanitize(String input) {
        if (input == null) {
            return null;
        }
        String masked = TOKEN_PATTERN.matcher(input).replaceAll("[REDACTED]");
        return USERINFO_PATTERN.matcher(masked).replaceAll("$1[REDACTED]@");
    }

    @ExceptionHandler({ProjectNotFoundException.class, ResourceNotFoundException.class})
    public ResponseEntity<ErrorEnvelope> handleNotFound(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ErrorEnvelope.of("NOT_FOUND", sanitize(ex.getMessage()), List.of()));
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ErrorEnvelope> handleBadRequest(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ErrorEnvelope.of("BAD_REQUEST", sanitize(ex.getMessage()), List.of()));
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ErrorEnvelope> handleUnauthorized(UnauthorizedException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ErrorEnvelope.of("UNAUTHORIZED", sanitize(ex.getMessage()), List.of()));
    }

    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<ErrorEnvelope> handleForbidden(ForbiddenException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ErrorEnvelope.of("FORBIDDEN", sanitize(ex.getMessage()), List.of()));
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ErrorEnvelope> handleConflict(ConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ErrorEnvelope.of("CONFLICT", sanitize(ex.getMessage()), List.of()));
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ErrorEnvelope> handleRateLimit(RateLimitExceededException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(ErrorEnvelope.of("RATE_LIMIT_EXCEEDED", sanitize(ex.getMessage()), List.of()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<?> handleValidationErrors(
            MethodArgumentNotValidException ex,
            HttpServletRequest request
    ) {
        if (isV1Api(request)) {
            List<ErrorDetail> details = ex.getBindingResult().getFieldErrors().stream()
                    .map(error -> new ErrorDetail(error.getField(), error.getDefaultMessage()))
                    .toList();
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ErrorEnvelope.of("VALIDATION_ERROR", "One or more validation errors occurred.", details));
        }

        Map<String, String> errors = new HashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(error -> errors.put(error.getField(), error.getDefaultMessage()));

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "One or more validation errors occurred."
        );
        problem.setTitle("Validation Failed");
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(problem);
    }

    private boolean isV1Api(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String path = (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath))
                ? uri.substring(contextPath.length())
                : uri;
        return "/api/v1".equals(path) || path.startsWith("/api/v1/");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorEnvelope> handleUnexpected(Exception ex) {
        log.error("Unhandled exception: {}", sanitize(ex.getMessage()));
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorEnvelope.of("INTERNAL_ERROR", "An unexpected error occurred.", List.of()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> handleIllegalArgument(
            IllegalArgumentException exception
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                DependencyContextGraphApiService.sanitize(exception.getMessage())
        );
        problem.setTitle("Invalid Request");
        return ResponseEntity.badRequest().body(problem);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleUnreadableMessage(
            HttpMessageNotReadableException exception
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Malformed JSON request body."
        );
        problem.setTitle("Invalid Request Body");
        return ResponseEntity.badRequest().body(problem);
    }

    @ExceptionHandler(AnalysisNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleAnalysisNotFound(
            AnalysisNotFoundException exception
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND,
                exception.getMessage()
        );
        problem.setTitle("Analysis Not Found");
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
    }

    @ExceptionHandler(AnalysisPersistenceException.class)
    public ResponseEntity<ProblemDetail> handleAnalysisPersistenceFailure(
            AnalysisPersistenceException exception
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                DependencyContextGraphApiService.sanitize(exception.getMessage())
        );
        problem.setTitle("Analysis Persistence Failed");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(problem);
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<ProblemDetail> handleIoException(
            IOException exception
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_GATEWAY,
                DependencyContextGraphApiService.sanitize(exception.getMessage())
        );
        problem.setTitle("Infrastructure or IO Failure");
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(problem);
    }
}
