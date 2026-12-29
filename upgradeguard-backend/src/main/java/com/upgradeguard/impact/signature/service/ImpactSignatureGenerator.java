package com.upgradeguard.impact.signature.service;

import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeResponse;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import com.upgradeguard.impact.signature.dto.ImpactSignatureEntry;
import com.upgradeguard.impact.signature.dto.ModuleImpactSignature;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Generates deterministic, order-independent SHA-256 impact signatures from
 * before/after dependency graph comparison results.
 */
@Component
public class ImpactSignatureGenerator {

    public static final String HASH_ALGORITHM = "SHA-256";
    private static final String SCHEMA_VERSION = "v1";

    private static final Comparator<ImpactSignatureEntry> ENTRY_COMPARATOR = Comparator
            .comparing((ImpactSignatureEntry e) -> e.changeType().name())
            .thenComparing(e -> nullSafe(e.versionlessKey()))
            .thenComparing(e -> nullSafe(e.beforeVersion()))
            .thenComparing(e -> nullSafe(e.afterVersion()))
            .thenComparing(e -> nullSafe(e.beforeScope()))
            .thenComparing(e -> nullSafe(e.afterScope()))
            .thenComparing(e -> e.beforeDepth() == null ? "" : e.beforeDepth().toString())
            .thenComparing(e -> e.afterDepth() == null ? "" : e.afterDepth().toString())
            .thenComparing(e -> e.beforeOptional() == null ? "" : e.beforeOptional().toString())
            .thenComparing(e -> e.afterOptional() == null ? "" : e.afterOptional().toString())
            .thenComparing(e -> String.join(",", e.beforeExclusions()))
            .thenComparing(e -> String.join(",", e.afterExclusions()))
            .thenComparing(e -> nullSafe(e.edgeFrom()))
            .thenComparing(e -> nullSafe(e.edgeTo()));

    public ModuleImpactSignature generateForModule(ModuleComparisonResponse comparison) {
        if (comparison == null) {
            throw new IllegalArgumentException("Module comparison is required.");
        }

        List<ImpactSignatureEntry> sortedEntries = comparison.changes().stream()
                .map(this::toEntry)
                .sorted(ENTRY_COMPARATOR)
                .toList();

        // Deduplicate identical canonical entries while preserving deterministic order.
        Set<ImpactSignatureEntry> uniqueEntries = new LinkedHashSet<>(sortedEntries);
        List<ImpactSignatureEntry> canonicalEntries = List.copyOf(uniqueEntries);

        String confidence = normalizeConfidence(comparison.comparisonConfidence());
        String beforeStatus = nullSafe(comparison.beforeStatus());
        String afterStatus = nullSafe(comparison.afterStatus());

        StringBuilder payload = new StringBuilder();
        payload.append("schema=").append(SCHEMA_VERSION).append(';');
        appendField(payload, "sourceFile", comparison.sourceFile());
        appendField(payload, "module", comparison.module());
        appendField(payload, "confidence", confidence);
        appendField(payload, "beforeStatus", beforeStatus);
        appendField(payload, "afterStatus", afterStatus);
        appendField(payload, "entryCount", String.valueOf(canonicalEntries.size()));

        for (ImpactSignatureEntry entry : canonicalEntries) {
            payload.append("entry={");
            appendField(payload, "type", entry.changeType().name());
            appendField(payload, "key", entry.versionlessKey());
            appendField(payload, "bv", entry.beforeVersion());
            appendField(payload, "av", entry.afterVersion());
            appendField(payload, "bs", entry.beforeScope());
            appendField(payload, "as", entry.afterScope());
            appendField(payload, "bd", entry.beforeDepth() == null ? null : entry.beforeDepth().toString());
            appendField(payload, "ad", entry.afterDepth() == null ? null : entry.afterDepth().toString());
            appendField(payload, "bo", entry.beforeOptional() == null ? null : entry.beforeOptional().toString());
            appendField(payload, "ao", entry.afterOptional() == null ? null : entry.afterOptional().toString());
            appendList(payload, "bx", entry.beforeExclusions());
            appendList(payload, "ax", entry.afterExclusions());
            appendField(payload, "ef", entry.edgeFrom());
            appendField(payload, "et", entry.edgeTo());
            payload.append("};");
        }

        String canonicalPayload = payload.toString();
        String hash = sha256Hex(canonicalPayload);
        boolean comparable = "FULL".equals(confidence);

        return new ModuleImpactSignature(
                comparison.sourceFile(),
                comparison.module(),
                HASH_ALGORITHM,
                hash,
                confidence,
                beforeStatus,
                afterStatus,
                comparison.hasChanges(),
                comparable,
                canonicalEntries.size(),
                canonicalEntries,
                canonicalPayload
        );
    }

    public ImpactSignature generateForContext(ContextComparisonResponse comparison) {
        if (comparison == null) {
            throw new IllegalArgumentException("Context comparison is required.");
        }

        List<ModuleImpactSignature> moduleSignatures = new ArrayList<>();
        for (ModuleComparisonResponse module : comparison.moduleComparisons()) {
            moduleSignatures.add(generateForModule(module));
        }

        moduleSignatures.sort(Comparator
                .comparing((ModuleImpactSignature m) -> nullSafe(m.sourceFile()))
                .thenComparing(m -> nullSafe(m.module()))
                .thenComparing(ModuleImpactSignature::signatureHash));

        String confidence = normalizeConfidence(comparison.comparisonConfidence());
        String beforeStatus = nullSafe(comparison.beforeStatus());
        String afterStatus = nullSafe(comparison.afterStatus());

        StringBuilder payload = new StringBuilder();
        payload.append("schema=").append(SCHEMA_VERSION).append(';');
        appendField(payload, "scope", "CONTEXT");
        appendField(payload, "confidence", confidence);
        appendField(payload, "beforeStatus", beforeStatus);
        appendField(payload, "afterStatus", afterStatus);
        appendField(payload, "moduleCount", String.valueOf(moduleSignatures.size()));

        for (ModuleImpactSignature mod : moduleSignatures) {
            payload.append("mod={");
            appendField(payload, "sourceFile", mod.sourceFile());
            appendField(payload, "module", mod.module());
            appendField(payload, "confidence", mod.confidence());
            appendField(payload, "hash", mod.signatureHash());
            payload.append("};");
        }

        String canonicalPayload = payload.toString();
        String hash = sha256Hex(canonicalPayload);
        boolean comparable = "FULL".equals(confidence);

        return new ImpactSignature(
                comparison.contextId(),
                comparison.jdkVersion(),
                comparison.operatingSystem(),
                comparison.userProperties(),
                comparison.activeProfiles(),
                comparison.inactiveProfiles(),
                HASH_ALGORITHM,
                hash,
                confidence,
                beforeStatus,
                afterStatus,
                comparison.hasChanges(),
                comparable,
                List.copyOf(moduleSignatures),
                canonicalPayload
        );
    }

    private ImpactSignatureEntry toEntry(DependencyChangeResponse change) {
        return new ImpactSignatureEntry(
                change.changeType(),
                change.versionlessKey(),
                change.beforeVersion(),
                change.afterVersion(),
                change.beforeScope(),
                change.afterScope(),
                change.beforeDepth(),
                change.afterDepth(),
                change.beforeOptional(),
                change.afterOptional(),
                change.beforeExclusions(),
                change.afterExclusions(),
                change.edgeFrom(),
                change.edgeTo()
        );
    }

    private String normalizeConfidence(String confidence) {
        if (confidence == null || confidence.isBlank()) {
            return "UNAVAILABLE";
        }
        return switch (confidence) {
            case "FULL", "PARTIAL", "UNAVAILABLE" -> confidence;
            default -> "UNAVAILABLE";
        };
    }

    private void appendField(StringBuilder sb, String name, String value) {
        sb.append(name).append('=');
        if (value == null) {
            sb.append("null");
        } else {
            sb.append(value.length()).append(':').append(value);
        }
        sb.append(';');
    }

    private void appendList(StringBuilder sb, String name, List<String> values) {
        sb.append(name).append("=[");
        for (int i = 0; i < values.size(); i++) {
            String v = values.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v == null ? "null" : v.length() + ":" + v);
        }
        sb.append("];");
    }

    private static String nullSafe(String value) {
        return Objects.toString(value, "");
    }

    private String sha256Hex(String payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance(HASH_ALGORITHM);
            byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable in this JVM.", e);
        }
    }
}
