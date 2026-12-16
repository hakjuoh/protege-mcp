package io.github.hakjuoh.protege_mcp.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PolicyVersionRangeTest {

    @Test
    void comparatorsAreEvaluatedOverMajorMinorPatchOnly() {
        PolicyVersionRange atLeast = PolicyVersionRange.parse(">=0.9.0");
        assertNotNull(atLeast);
        assertTrue(atLeast.accepts("0.9.0"));
        assertTrue(atLeast.accepts("0.9.0-dev"), "a pre-release qualifier is ignored");
        assertTrue(atLeast.accepts("0.10.2"));
        assertTrue(atLeast.accepts("1.0.0+build.5"));
        assertFalse(atLeast.accepts("0.8.6"));
        assertFalse(atLeast.accepts("not-a-version"));
        assertFalse(atLeast.accepts(null));
    }

    @Test
    void conjunctionsAndBareVersionsWork() {
        PolicyVersionRange bounded = PolicyVersionRange.parse(">=0.9.0 <1.0.0");
        assertNotNull(bounded);
        assertTrue(bounded.accepts("0.9.5"));
        assertFalse(bounded.accepts("1.0.0"));
        assertFalse(bounded.accepts("0.8.9"));

        assertTrue(PolicyVersionRange.parse("0.9.0").accepts("0.9.0"));
        assertFalse(PolicyVersionRange.parse("=0.9.0").accepts("0.9.1"));
        assertTrue(PolicyVersionRange.parse(">0.9.0").accepts("0.9.1"));
        assertFalse(PolicyVersionRange.parse(">0.9.0").accepts("0.9.0"));
        assertTrue(PolicyVersionRange.parse("<=0.9.0").accepts("0.9.0"));
    }

    @Test
    void malformedRangesAreRejectedEverywhere() {
        for (String bad : new String[] {"", " ", "latest", ">=0.9", "^0.9.0", "~0.9.0", ">=0.9.0 ||",
            ">=0.9.0  <1.0.0", " >=0.9.0", ">=0.9.0 ", "=>0.9.0", ">=v0.9.0", "x".repeat(200)}) {
            assertNull(PolicyVersionRange.parse(bad), "'" + bad + "'");
        }
        assertNull(PolicyVersionRange.parse(2));
        assertNull(PolicyVersionRange.parse(null));
    }

    @Test
    void currentRangeAcceptsTheRunningVersion() {
        PolicyVersionRange current = PolicyVersionRange.parse(PolicyVersionRange.currentRange());
        assertNotNull(current);
        assertTrue(current.accepts(PolicyVersionRange.runtimeVersion()));
        assertEquals(">=", PolicyVersionRange.currentRange().substring(0, 2));
    }

    @Test
    void lowerBoundAtLeastUsesTheGreatestLowerComparator() {
        assertTrue(PolicyVersionRange.parse(">=0.9.1").lowerBoundAtLeast("0.9.1"));
        assertFalse(PolicyVersionRange.parse(">=0.9.0").lowerBoundAtLeast("0.9.1"));
        assertTrue(PolicyVersionRange.parse(">=0.9.0 >=0.9.2 <1.0.0").lowerBoundAtLeast("0.9.1"));
        assertTrue(PolicyVersionRange.parse("=0.9.1").lowerBoundAtLeast("0.9.1"));
        assertFalse(PolicyVersionRange.parse("<1.0.0").lowerBoundAtLeast("0.9.0"));
    }
}
