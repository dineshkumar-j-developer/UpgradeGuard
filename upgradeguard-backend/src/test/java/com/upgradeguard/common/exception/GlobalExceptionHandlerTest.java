package com.upgradeguard.common.exception;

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

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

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
    }

    record SamplePayload(@NotBlank(message = "name is required") String name) {
    }
}
