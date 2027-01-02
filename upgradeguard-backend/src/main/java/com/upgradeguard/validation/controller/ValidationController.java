package com.upgradeguard.validation.controller;

import com.upgradeguard.common.exception.UnauthorizedException;
import com.upgradeguard.security.AuthenticatedUser;
import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.dto.ValidationResponse;
import com.upgradeguard.validation.service.ValidationOrchestrationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/validation")
public class ValidationController {

    private final ValidationOrchestrationService validationOrchestrationService;
    private final boolean validationEnabled;

    public ValidationController(ValidationOrchestrationService validationOrchestrationService) {
        this(validationOrchestrationService, true);
    }

    @Autowired
    public ValidationController(
            ValidationOrchestrationService validationOrchestrationService,
            @Value("${upgradeguard.validation.enabled:false}") boolean validationEnabled
    ) {
        this.validationOrchestrationService = validationOrchestrationService;
        this.validationEnabled = validationEnabled;
    }

    @PostMapping("/run")
    public ResponseEntity<ValidationResponse> runValidation(
            @Valid @RequestBody ValidationRequest request
    ) throws IOException, InterruptedException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser user) || user.id() == null) {
            throw new UnauthorizedException("Authentication is required.");
        }
        if (!validationEnabled) {
            throw new IllegalStateException(
                    "Docker validation endpoint is disabled by security policy (ADR-006: upgradeguard.validation.enabled=false)."
            );
        }
        ValidationResponse response = validationOrchestrationService.validate(request);
        return ResponseEntity.ok(response);
    }
}
