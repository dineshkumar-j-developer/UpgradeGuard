package com.upgradeguard.upgrade.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class MavenVersionComparatorTest {

    @Test
    void shouldSelectHighestNewerStableVersionIgnoringPreReleases() {
        List<String> available = List.of(
                "1.0.0",
                "1.2.0",
                "1.10.0",
                "1.10.1-SNAPSHOT",
                "2.0.0-alpha.1",
                "2.0.0-beta.2",
                "2.0.0-RC1",
                "2.0.0-M1"
        );

        Optional<String> best = MavenVersionComparator.findHighestNewerStableVersion("1.2.0", available);
        assertEquals(Optional.of("1.10.0"), best);
    }

    @Test
    void shouldReturnEmptyWhenNoNewerStableVersionExists() {
        List<String> available = List.of("1.0.0", "1.1.0", "2.0.0-SNAPSHOT", "2.0.0-RC1");
        assertTrue(MavenVersionComparator.findHighestNewerStableVersion("1.1.0", available).isEmpty());
        assertTrue(MavenVersionComparator.findHighestNewerStableVersion("2.0.0", available).isEmpty());
    }

    @Test
    void shouldRejectNonConcreteOrInvalidVersions() {
        assertFalse(MavenVersionComparator.isConcreteVersion(null));
        assertFalse(MavenVersionComparator.isConcreteVersion("  "));
        assertFalse(MavenVersionComparator.isConcreteVersion("${jackson.version}"));
        assertFalse(MavenVersionComparator.isConcreteVersion("[1.0,2.0)"));

        assertTrue(MavenVersionComparator.findHighestNewerStableVersion("${ver}", List.of("1.0.0")).isEmpty());
        assertTrue(MavenVersionComparator.findHighestNewerStableVersion("1.0.0", List.of("not-a-version", "")).isEmpty());
    }

    @Test
    void shouldClassifyPatchMinorAndMajorCorrectly() {
        assertEquals("PATCH", MavenVersionComparator.classifyUpdateType("1.2.3", "1.2.4"));
        assertEquals("MINOR", MavenVersionComparator.classifyUpdateType("1.2.3", "1.3.0"));
        assertEquals("MAJOR", MavenVersionComparator.classifyUpdateType("1.2.3", "2.0.0"));
        assertEquals("MINOR", MavenVersionComparator.classifyUpdateType("1.2", "1.5"));
    }
}
