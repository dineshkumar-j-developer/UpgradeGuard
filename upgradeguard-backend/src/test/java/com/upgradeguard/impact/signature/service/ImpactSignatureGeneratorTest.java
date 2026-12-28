package com.upgradeguard.impact.signature.service;

import com.upgradeguard.impact.comparison.dto.ContextComparisonResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeResponse;
import com.upgradeguard.impact.comparison.dto.DependencyChangeType;
import com.upgradeguard.impact.comparison.dto.ModuleComparisonResponse;
import com.upgradeguard.impact.signature.dto.ImpactSignature;
import com.upgradeguard.impact.signature.dto.ModuleImpactSignature;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImpactSignatureGeneratorTest {

    private final ImpactSignatureGenerator generator = new ImpactSignatureGenerator();

    @Test
    void shouldProduceIdenticalSignaturesForEquivalentComparisonResultsRegardlessOfOrdering() {
        DependencyChangeResponse c1 = new DependencyChangeResponse(
                DependencyChangeType.VERSION_CHANGED,
                "com.a:lib:jar", "1.0", "2.0", "compile", "compile",
                1, 1, false, false, List.of("z:ex", "a:ex"), List.of("m:ex", "b:ex"),
                null, null, "detail-one"
        );
        DependencyChangeResponse c2 = new DependencyChangeResponse(
                DependencyChangeType.ADDED,
                "com.b:extra:jar", null, "3.0", null, "runtime",
                null, 2, null, false, List.of(), List.of(),
                "com.app:root:1.0", "com.b:extra:jar:3.0", "detail-two"
        );
        DependencyChangeResponse c1ReorderedEx = new DependencyChangeResponse(
                DependencyChangeType.VERSION_CHANGED,
                "com.a:lib:jar", "1.0", "2.0", "compile", "compile",
                1, 1, false, false, List.of("a:ex", "z:ex"), List.of("b:ex", "m:ex"),
                null, null, "different wording should not change signature"
        );

        ModuleComparisonResponse modForward = new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "COMPLETE", "FULL",
                true, List.of(c1, c2), List.of()
        );
        ModuleComparisonResponse modReversed = new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "COMPLETE", "FULL",
                true, List.of(c2, c1ReorderedEx), List.of()
        );

        ModuleImpactSignature sigA = generator.generateForModule(modForward);
        ModuleImpactSignature sigB = generator.generateForModule(modReversed);

        assertEquals(sigA.signatureHash(), sigB.signatureHash());
        assertEquals(sigA.canonicalPayload(), sigB.canonicalPayload());
        assertEquals(64, sigA.signatureHash().length());
        assertTrue(sigA.comparable());
    }

    @Test
    void shouldProduceDifferentSignaturesWhenVersionOrStructuralChangeDiffers() {
        DependencyChangeResponse ver12 = new DependencyChangeResponse(
                DependencyChangeType.VERSION_CHANGED,
                "com.a:lib:jar", "1.0", "2.0", "compile", "compile",
                1, 1, false, false, List.of(), List.of(), null, null, ""
        );
        DependencyChangeResponse ver13 = new DependencyChangeResponse(
                DependencyChangeType.VERSION_CHANGED,
                "com.a:lib:jar", "1.0", "3.0", "compile", "compile",
                1, 1, false, false, List.of(), List.of(), null, null, ""
        );
        DependencyChangeResponse scopeChange = new DependencyChangeResponse(
                DependencyChangeType.SCOPE_CHANGED,
                "com.a:lib:jar", "1.0", "1.0", "compile", "runtime",
                1, 1, false, false, List.of(), List.of(), null, null, ""
        );

        ModuleImpactSignature s1 = generator.generateForModule(new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "COMPLETE", "FULL", true, List.of(ver12), List.of()
        ));
        ModuleImpactSignature s2 = generator.generateForModule(new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "COMPLETE", "FULL", true, List.of(ver13), List.of()
        ));
        ModuleImpactSignature s3 = generator.generateForModule(new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "COMPLETE", "FULL", true, List.of(scopeChange), List.of()
        ));

        assertNotEquals(s1.signatureHash(), s2.signatureHash());
        assertNotEquals(s1.signatureHash(), s3.signatureHash());
        assertNotEquals(s2.signatureHash(), s3.signatureHash());
    }

    @Test
    void shouldNotTreatPartialOrUnavailableSignaturesAsEquivalentToFull() {
        DependencyChangeResponse change = new DependencyChangeResponse(
                DependencyChangeType.VERSION_CHANGED,
                "com.a:lib:jar", "1.0", "2.0", "compile", "compile",
                1, 1, false, false, List.of(), List.of(), null, null, ""
        );

        ModuleImpactSignature full = generator.generateForModule(new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "COMPLETE", "FULL", true, List.of(change), List.of()
        ));
        ModuleImpactSignature partial = generator.generateForModule(new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "PARTIAL", "PARTIAL", true, List.of(change), List.of()
        ));
        ModuleImpactSignature unavailable = generator.generateForModule(new ModuleComparisonResponse(
                "pom.xml", "com.app:root:1.0", "COMPLETE", "FAILED", "UNAVAILABLE", true, List.of(change), List.of()
        ));

        assertTrue(full.comparable());
        assertFalse(partial.comparable());
        assertFalse(unavailable.comparable());
        assertNotEquals(full.signatureHash(), partial.signatureHash());
        assertNotEquals(full.signatureHash(), unavailable.signatureHash());
        assertNotEquals(partial.signatureHash(), unavailable.signatureHash());
    }

    @Test
    void shouldGenerateStableContextSignatureAcrossReorderedModulesAndNoChangeCase() {
        ModuleComparisonResponse modA = new ModuleComparisonResponse(
                "mod-a/pom.xml", "com.app:mod-a:1.0", "COMPLETE", "COMPLETE", "FULL", false, List.of(), List.of()
        );
        ModuleComparisonResponse modB = new ModuleComparisonResponse(
                "mod-b/pom.xml", "com.app:mod-b:1.0", "COMPLETE", "COMPLETE", "FULL", false, List.of(), List.of()
        );

        ContextComparisonResponse ctx1 = new ContextComparisonResponse(
                "ctx-1", "17", null, Map.of("k", "v"), Set.of("p1"), Set.of("p2"),
                "COMPLETE", "COMPLETE", "FULL", false, List.of(modA, modB)
        );
        ContextComparisonResponse ctx2 = new ContextComparisonResponse(
                "ctx-2", "21", null, Map.of("k", "v"), Set.of("p1"), Set.of("p2"),
                "COMPLETE", "COMPLETE", "FULL", false, List.of(modB, modA)
        );

        ImpactSignature sig1 = generator.generateForContext(ctx1);
        ImpactSignature sig2 = generator.generateForContext(ctx2);

        assertFalse(sig1.hasChanges());
        assertTrue(sig1.comparable());
        assertEquals(2, sig1.moduleSignatures().size());
        // Different context IDs with identical module impacts share the same canonical hash.
        assertEquals(sig1.signatureHash(), sig2.signatureHash());
    }
}
