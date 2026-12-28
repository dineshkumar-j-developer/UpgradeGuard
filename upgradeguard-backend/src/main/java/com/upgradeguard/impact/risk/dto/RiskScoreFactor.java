package com.upgradeguard.impact.risk.dto;

public record RiskScoreFactor(
        String factor,
        int count,
        int unitWeight,
        int cap,
        int contribution,
        String explanation
) {
}
