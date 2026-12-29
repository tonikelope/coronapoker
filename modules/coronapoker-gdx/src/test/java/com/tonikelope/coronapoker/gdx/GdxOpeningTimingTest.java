/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class GdxOpeningTimingTest {
    @Test void intervalsBelongToTheFrameThatStartedThem() {
        var timing = new GdxOpeningTiming();
        assertFalse(timing.sample(0, true, false, false));
        assertFalse(timing.sample(30_000_000L, true, true, false));
        assertFalse(timing.sample(40_000_000L, false, false, false));
        assertFalse(timing.sample(60_000_000L, false, false, true));
        assertFalse(timing.sample(68_000_000L, false, false, true));
        assertFalse(timing.sample(80_000_000L, false, false, false));
        assertTrue(timing.summary().endsWith("LOAD=1/30.00/30.00 HANDOFF=1/10.00/10.00"
                + " TABLE=1/20.00/20.00 DROP=2/10.00/12.00"));
        assertTrue(timing.sample(1_080_000_000L, false, false, false));
    }

    @Test void stopsEvenWhenCountersAreDisabled() {
        var timing = new GdxOpeningTiming();
        assertFalse(timing.sample(1L, false, false, false));
        assertTrue(timing.sample(15_000_000_001L, false, false, false));
        assertFalse(timing.summary().contains("DROP="));
    }
}
