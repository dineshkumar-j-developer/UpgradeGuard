
package com.upgradeguard.dependency.discovery;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DependencyDuplicateAnalyzerTest {

    private final DependencyDuplicateAnalyzer analyzer =
            new DependencyDuplicateAnalyzer();

    @Test
    void shouldIdentifyDuplicatesWithinSameModule() {

        DependencyDeclaration first =
                new DependencyDeclaration(
                        "org.apache.commons",
                        "commons-lang3",
                        "3.17.0",
                        "compile",
                        false,
                        "user-service/pom.xml",
                        "DIRECT"
                );

        DependencyDeclaration second =
                new DependencyDeclaration(
                        "org.apache.commons",
                        "commons-lang3",
                        "3.17.0",
                        "compile",
                        false,
                        "user-service/pom.xml",
                        "DIRECT"
                );

        DependencyDeclaration third =
                new DependencyDeclaration(
                        "org.apache.commons",
                        "commons-lang3",
                        "3.17.0",
                        "compile",
                        false,
                        "payment-service/pom.xml",
                        "DIRECT"
                );

        List<DependencyDeclaration> duplicates =
                analyzer.findDuplicates(
                        List.of(first, second, third)
                );

        assertEquals(2, duplicates.size());
        assertTrue(duplicates.contains(first));
        assertTrue(duplicates.contains(second));
        assertFalse(duplicates.contains(third));
    }
}
