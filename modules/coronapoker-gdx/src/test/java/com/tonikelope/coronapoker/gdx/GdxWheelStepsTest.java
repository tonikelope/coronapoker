/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GdxWheelStepsTest {
    @Test
    void listsKeepFractionsWithoutRepeatingOrLosingWholeRows() {
        var list = new GdxListScroll();
        for (int i = 0; i < 8; i++) list.wheel(.125f, 20, 5);
        assertEquals(1, list.first());
        list.wheel(4.5f, 20, 5);
        assertEquals(5, list.first());
        list.wheel(-1f, 20, 5);
        assertEquals(4, list.first());
        list.wheel(50f, 20, 5);
        assertEquals(15, list.first());
        list.wheel(.75f, 20, 5);
        list.reset();
        list.wheel(.25f, 20, 5);
        list.wheel(Float.NaN, 20, 5);
        assertEquals(0, list.first());
    }
}
