package com.upgradeguard.validation.dto;

public enum ValidationResultStatus {
    PASSED,
    COMPILATION_FAILED,
    TEST_FAILED,
    DEPENDENCY_RESOLUTION_FAILED,
    TIMED_OUT,
    INFRASTRUCTURE_FAILED,
    CANCELLED
}
