package com.upgradeguard.impact.analyzer.dto;

public enum CompatibilityStatus {
    CONFIRMED_BREAKING_CHANGE,
    POTENTIAL_BREAKING_CHANGE,
    COMPATIBLE,
    UNRESOLVED,
    INSUFFICIENT_EVIDENCE
}
