package com.upgradeguard.common.exception;

import com.upgradeguard.analysis.exception.AnalysisNotFoundException;
import com.upgradeguard.analysis.exception.AnalysisPersistenceException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new TestEndpointsController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void legacyApiValidationErrorReturnsProblemDetail() throws Exception {
        mockMvc.perform(post("/api/legacy/sample")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("One or more validation errors occurred."))
                .andExpect(jsonPath("$.errors.name").value("name is required"));
    }

    @Test
    void v1ApiValidationErrorReturnsErrorEnvelope() throws Exception {
        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("One or more validation errors occurred."))
                .andExpect(jsonPath("$.error.details[0].field").value("name"))
                .andExpect(jsonPath("$.error.details[0].reason").value("name is required"))
                .andExpect(jsonPath("$.error.requestId").isNotEmpty());
    }

    @Test
    void authAndForbiddenHandlersRemainUnchanged() throws Exception {
        mockMvc.perform(get("/api/v1/unauthorized"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/forbidden"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    void noDuplicateExceptionHandlerMappingsExist() {
        Set<Class<? extends Throwable>> seen = new HashSet<>();
        for (Method method : GlobalExceptionHandler.class.getDeclaredMethods()) {
            ExceptionHandler annotation = method.getAnnotation(ExceptionHandler.class);
            if (annotation != null) {
                for (Class<? extends Throwable> exType : annotation.value()) {
                    assertTrue(seen.add(exType), "Duplicate @ExceptionHandler mapping for " + exType.getName());
                }
            }
        }
    }

    @Test
    void v1ApiStandardizesAllExceptionHandlersToErrorEnvelopeAndSanitizesDetails() throws Exception {
        mockMvc.perform(get("/api/v1/illegal-arg"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.error.requestId").isNotEmpty());

        mockMvc.perform(get("/api/v1/illegal-state"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"))
                .andExpect(jsonPath("$.error.message").value("Job is not completed yet."))
                .andExpect(jsonPath("$.error.requestId").isNotEmpty());

        mockMvc.perform(post("/api/v1/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.error.message").value("Malformed JSON request body."));

        mockMvc.perform(get("/api/v1/analysis-not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.error.message").value(not(containsString("ghp_secret123456"))))
                .andExpect(jsonPath("$.error.message").value(not(containsString("/var/secrets/key"))));

        mockMvc.perform(get("/api/v1/analysis-persistence-error"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.error.message").value("Analysis persistence failed."))
                .andExpect(jsonPath("$.error.message").value(not(containsString("SELECT"))));

        mockMvc.perform(get("/api/v1/io-error"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("BAD_GATEWAY"))
                .andExpect(jsonPath("$.error.message").value("An upstream infrastructure or I/O error occurred."));
    }

    @RestController
    static class TestEndpointsController {
        @PostMapping("/api/legacy/sample")
        void legacy(@Valid @RequestBody SamplePayload payload) {
        }

        @PostMapping("/api/v1/projects")
        void v1(@Valid @RequestBody SamplePayload payload) {
        }

        @GetMapping("/api/v1/unauthorized")
        void unauthorized() {
            throw new UnauthorizedException("Invalid credentials.");
        }

        @GetMapping("/api/v1/forbidden")
        void forbidden() {
            throw new ForbiddenException("Access denied.");
        }

        @GetMapping("/api/v1/illegal-arg")
        void illegalArg() {
            throw new IllegalArgumentException("Invalid parameter value.");
        }

        @GetMapping("/api/v1/illegal-state")
        void illegalState() {
            throw new IllegalStateException("Job is not completed yet.");
        }

        @GetMapping("/api/v1/analysis-not-found")
        void analysisNotFound() {
            throw new AnalysisNotFoundException("Not found for ghp_secret123456 at /var/secrets/key");
        }

        @GetMapping("/api/v1/analysis-persistence-error")
        void analysisPersistenceError() {
            throw new AnalysisPersistenceException("SELECT * FROM users WHERE password='x'", new RuntimeException("db"));
        }

        @GetMapping("/api/v1/io-error")
        void ioError() throws IOException {
            throw new IOException("Connection reset to https://user:pass@internal.host/repo");
        }
    }

    record SamplePayload(@NotBlank(message = "name is required") String name) {
    }
}
