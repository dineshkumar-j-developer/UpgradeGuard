package com.upgradeguard.validation.controller;

import com.upgradeguard.validation.dto.ValidationRequest;
import com.upgradeguard.validation.dto.ValidationResponse;
import com.upgradeguard.validation.service.ValidationOrchestrationService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/validation")
public class ValidationController {

    private final ValidationOrchestrationService validationOrchestrationService;

    public ValidationController(ValidationOrchestrationService validationOrchestrationService) {
        this.validationOrchestrationService = validationOrchestrationService;
    }

    @PostMapping("/run")
    public ResponseEntity<ValidationResponse> runValidation(
            @Valid @RequestBody ValidationRequest request
    ) throws IOException, InterruptedException {
        ValidationResponse response = validationOrchestrationService.validate(request);
        return ResponseEntity.ok(response);
    }
}
