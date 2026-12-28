package com.upgradeguard.impact.reduction.service;

import com.upgradeguard.impact.reduction.dto.RepresentativeContextGroup;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildContextReducerTest {

    private final BuildContextReducer reducer = new BuildContextReducer();

    @Test
    void shouldGroupIdenticalFullSignaturesAndKeepDifferentSignaturesSeparate() {
        ImpactSignature c1 = sig("ctx-1", "17", Map.of("env", "prod"), Set.of("p1"), "hash-A", "FULL", true);
        ImpactSignature c2 = sig("ctx-2", "21", Map.of(), Set.of(), "hash-A", "FULL", true);
        ImpactSignature c3 = sig("ctx-3", "21", Map.of(), Set.of("p2"), "hash-B", "FULL", true);

        BuildContextReducer.ReductionResult result = reducer.reduce(List.of(c1, c2, c3));

        assertEquals(3, result.summary().originalContextCount());
        assertEquals(2, result.summary().selectedRepresentativeCount());
        assertEquals(1, result.summary().reducedContextCount());
        assertEquals(1, result.summary().equivalentGroupCount());
        assertEquals(0, result.summary().nonComparableContextCount());
        assertEquals(3, result.summary().coveredContextCount());
        assertTrue(result.summary().allContextsCovered());

        // ctx-2 has fewer userProperties and activeProfiles than ctx-1, so it wins deterministically.
        RepresentativeContextGroup grpA = result.groups().stream()
                .filter(g -> "hash-A".equals(g.signatureHash()))
                .findFirst().orElseThrow();
        assertTrue(grpA.grouped());
        assertEquals("ctx-2", grpA.representativeContextId());
        assertEquals(List.of("ctx-1", "ctx-2"), grpA.representedContextIds());
        assertEquals(2, grpA.representedCount());

        RepresentativeContextGroup grpB = result.groups().stream()
                .filter(g -> "hash-B".equals(g.signatureHash()))
                .findFirst().orElseThrow();
        assertFalse(grpB.grouped());
        assertEquals("ctx-3", grpB.representativeContextId());
        assertEveryContextCoveredExactlyOnce(List.of("ctx-1", "ctx-2", "ctx-3"), result.groups());
    }

    @Test
    void shouldNeverGroupPartialOrUnavailableContextsEvenWithSameHash() {
        ImpactSignature p1 = sig("ctx-p1", "17", Map.of(), Set.of(), "same-hash", "PARTIAL", false);
        ImpactSignature p2 = sig("ctx-p2", "21", Map.of(), Set.of(), "same-hash", "PARTIAL", false);
        ImpactSignature u1 = sig("ctx-u1", "21", Map.of(), Set.of(), "same-hash", "UNAVAILABLE", false);
        ImpactSignature f1 = sig("ctx-f1", "21", Map.of(), Set.of(), "same-hash", "FULL", true);

        BuildContextReducer.ReductionResult result = reducer.reduce(List.of(p1, p2, u1, f1));

        assertEquals(4, result.summary().originalContextCount());
        assertEquals(4, result.summary().selectedRepresentativeCount());
        assertEquals(0, result.summary().reducedContextCount());
        assertEquals(0, result.summary().equivalentGroupCount());
        assertEquals(3, result.summary().nonComparableContextCount());
        assertTrue(result.summary().allContextsCovered());
        assertTrue(result.groups().stream().noneMatch(RepresentativeContextGroup::grouped));
        assertEveryContextCoveredExactlyOnce(List.of("ctx-p1", "ctx-p2", "ctx-u1", "ctx-f1"), result.groups());
    }

    @Test
    void shouldBeDeterministicRegardlessOfInputOrder() {
        ImpactSignature a = sig("ctx-a", "21", Map.of(), Set.of(), "hash-X", "FULL", true);
        ImpactSignature b = sig("ctx-b", "17", Map.of(), Set.of(), "hash-X", "FULL", true);
        ImpactSignature c = sig("ctx-c", "21", Map.of(), Set.of(), "hash-Y", "PARTIAL", false);

        BuildContextReducer.ReductionResult forward = reducer.reduce(List.of(a, b, c));
        BuildContextReducer.ReductionResult reversed = reducer.reduce(List.of(c, b, a));

        assertEquals(forward.summary(), reversed.summary());
        assertEquals(forward.groups(), reversed.groups());
    }

    @Test
    void shouldHandleEmptyAndSingleContextInputs() {
        BuildContextReducer.ReductionResult empty = reducer.reduce(List.of());
        assertEquals(0, empty.summary().originalContextCount());
        assertEquals(0, empty.summary().selectedRepresentativeCount());
        assertEquals(0.0, empty.summary().reductionRatio());
        assertTrue(empty.summary().allContextsCovered());
        assertTrue(empty.groups().isEmpty());

        ImpactSignature single = sig("ctx-1", "21", Map.of(), Set.of(), "hash-1", "FULL", true);
        BuildContextReducer.ReductionResult singleResult = reducer.reduce(List.of(single));
        assertEquals(1, singleResult.summary().originalContextCount());
        assertEquals(1, singleResult.summary().selectedRepresentativeCount());
        assertEquals(0, singleResult.summary().reducedContextCount());
        assertEquals(1, singleResult.groups().size());
        assertFalse(singleResult.groups().get(0).grouped());
    }

    private void assertEveryContextCoveredExactlyOnce(
            List<String> expectedIds,
            List<RepresentativeContextGroup> groups
    ) {
        List<String> seen = new ArrayList<>();
        for (RepresentativeContextGroup group : groups) {
            seen.addAll(group.representedContextIds());
        }
        assertEquals(expectedIds.size(), seen.size());
        assertEquals(new HashSet<>(expectedIds), new HashSet<>(seen));
    }

    private ImpactSignature sig(
            String id,
            String jdk,
            Map<String, String> userProps,
            Set<String> activeProfiles,
            String hash,
            String confidence,
            boolean comparable
    ) {
        return new ImpactSignature(
                id, jdk, null, userProps, activeProfiles, Set.of(),
                "SHA-256", hash, confidence,
                "COMPLETE", "FULL".equals(confidence) ? "COMPLETE" : confidence,
                true, comparable, List.of(), "canonical:" + hash
        );
    }
}
