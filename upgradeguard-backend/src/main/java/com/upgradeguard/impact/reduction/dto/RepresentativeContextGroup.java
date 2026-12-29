package com.upgradeguard.impact.reduction.dto;

import com.upgradeguard.impact.signature.dto.ImpactSignature;

import java.util.List;

public record RepresentativeContextGroup(
        String groupId,
        String representativeContextId,
        ImpactSignature representativeContext,
        List<String> representedContextIds,
        int representedCount,
        boolean grouped,
        String signatureHash,
        String confidence,
        String reason
) {
    public RepresentativeContextGroup {
        representedContextIds = representedContextIds == null
                ? List.of()
                : List.copyOf(representedContextIds);
    }
}
