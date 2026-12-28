package com.upgradeguard.impact.reduction.service;

import com.upgradeguard.dependency.dto.OperatingSystemInput;
import com.upgradeguard.impact.reduction.dto.ContextReductionSummaryResponse;
import com.upgradeguard.impact.reduction.dto.RepresentativeContextGroup;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Deterministically groups build contexts sharing identical FULL-confidence impact
 * signatures and retains PARTIAL/UNAVAILABLE contexts individually.
 */
@Component
public class BuildContextReducer {

    private static final Comparator<ImpactSignature> REPRESENTATIVE_COMPARATOR = Comparator
            .comparingInt((ImpactSignature s) -> s.userProperties().size())
            .thenComparingInt(s -> s.activeProfiles().size())
            .thenComparing(s -> nullSafe(s.jdkVersion()))
            .thenComparing(s -> osSortKey(s.operatingSystem()))
            .thenComparing(s -> nullSafe(s.contextId()));

    public ReductionResult reduce(List<ImpactSignature> signatures) {
        if (signatures == null || signatures.isEmpty()) {
            return new ReductionResult(
                    new ContextReductionSummaryResponse(0, 0, 0, 0, 0, 0, true, 0.0),
                    List.of()
            );
        }

        Map<String, List<ImpactSignature>> fullByHash = new TreeMap<>();
        List<ImpactSignature> nonComparable = new ArrayList<>();

        for (ImpactSignature sig : signatures) {
            if (sig == null) {
                continue;
            }
            if ("FULL".equals(sig.confidence()) && sig.comparable()) {
                fullByHash.computeIfAbsent(sig.signatureHash(), ignored -> new ArrayList<>())
                        .add(sig);
            } else {
                nonComparable.add(sig);
            }
        }

        List<RepresentativeContextGroup> rawGroups = new ArrayList<>();
        int equivalentGroupCount = 0;

        for (Map.Entry<String, List<ImpactSignature>> entry : fullByHash.entrySet()) {
            List<ImpactSignature> members = new ArrayList<>(entry.getValue());
            members.sort(REPRESENTATIVE_COMPARATOR);

            ImpactSignature representative = members.get(0);
            List<String> representedIds = members.stream()
                    .map(ImpactSignature::contextId)
                    .sorted()
                    .toList();
            boolean grouped = members.size() > 1;
            if (grouped) {
                equivalentGroupCount++;
            }

            String reason = grouped
                    ? "Grouped " + members.size()
                            + " contexts with identical FULL impact signature "
                            + entry.getKey() + "."
                    : "Unique FULL impact signature; retained as its own validation candidate.";

            rawGroups.add(new RepresentativeContextGroup(
                    null,
                    representative.contextId(),
                    representative,
                    representedIds,
                    representedIds.size(),
                    grouped,
                    entry.getKey(),
                    "FULL",
                    reason
            ));
        }

        // Sort non-comparable contexts deterministically and NEVER group them together.
        nonComparable.sort(Comparator.comparing(s -> nullSafe(s.contextId())));
        for (ImpactSignature sig : nonComparable) {
            String reason = "Retained individually because signature confidence is "
                    + sig.confidence()
                    + " (non-comparable); cannot be safely grouped.";
            rawGroups.add(new RepresentativeContextGroup(
                    null,
                    sig.contextId(),
                    sig,
                    List.of(sig.contextId()),
                    1,
                    false,
                    sig.signatureHash(),
                    sig.confidence(),
                    reason
            ));
        }

        // Assign deterministic group IDs ordered by representative context ID.
        rawGroups.sort(Comparator.comparing(g -> nullSafe(g.representativeContextId())));
        List<RepresentativeContextGroup> finalGroups = new ArrayList<>(rawGroups.size());
        int coveredCount = 0;
        for (int i = 0; i < rawGroups.size(); i++) {
            RepresentativeContextGroup g = rawGroups.get(i);
            coveredCount += g.representedCount();
            finalGroups.add(new RepresentativeContextGroup(
                    "grp-" + (i + 1),
                    g.representativeContextId(),
                    g.representativeContext(),
                    g.representedContextIds(),
                    g.representedCount(),
                    g.grouped(),
                    g.signatureHash(),
                    g.confidence(),
                    g.reason()
            ));
        }

        int originalCount = signatures.stream().filter(Objects::nonNull).toList().size();
        int selectedCount = finalGroups.size();
        int reducedCount = Math.max(0, originalCount - selectedCount);
        double ratio = originalCount == 0 ? 0.0 : (double) reducedCount / originalCount;

        ContextReductionSummaryResponse summary = new ContextReductionSummaryResponse(
                originalCount,
                selectedCount,
                reducedCount,
                equivalentGroupCount,
                nonComparable.size(),
                coveredCount,
                coveredCount == originalCount,
                ratio
        );

        return new ReductionResult(summary, List.copyOf(finalGroups));
    }

    private static String osSortKey(OperatingSystemInput os) {
        if (os == null) {
            return "";
        }
        return nullSafe(os.family()) + "|" + nullSafe(os.name())
                + "|" + nullSafe(os.arch()) + "|" + nullSafe(os.version());
    }

    private static String nullSafe(String value) {
        return Objects.toString(value, "");
    }

    public record ReductionResult(
            ContextReductionSummaryResponse summary,
            List<RepresentativeContextGroup> groups
    ) {
    }
}
