package com.upgradeguard.impact.signature.dto;

import java.util.List;

public record ModuleImpactSignature(
        String sourceFile,
        String module,
        String algorithm,
        String signatureHash,
        String confidence,
        String beforeStatus,
        String afterStatus,
        boolean hasChanges,
        boolean comparable,
        int changeCount,
        List<ImpactSignatureEntry> entries,
        String canonicalPayload
) {
    public ModuleImpactSignature {
        entries = entries == null ? List.of() : List.copyOf(entries);
    }
}
