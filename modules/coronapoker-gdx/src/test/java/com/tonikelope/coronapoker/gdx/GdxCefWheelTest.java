/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GdxCefWheelTest {
    @Test
    void inclusiveWindowEdgesStayInsideTheBrowser() {
        assertEquals(0, GdxCefWheel.coordinate(0f, 624));
        assertEquals(312, GdxCefWheel.coordinate(.5f, 624));
        assertEquals(623, GdxCefWheel.coordinate(.9999f, 624));
        assertEquals(350, GdxCefWheel.coordinate(1f, 351));
    }

    @Test
    void preservesDirectionDistanceAndSubpixelMotionPerWindow() {
        var wheel = new GdxCefWheel();
        assertEquals(-96, wheel.pixels(1f));
        assertEquals(240, wheel.pixels(-2.5f));
        assertEquals(0, wheel.pixels(1f / 128));
        assertEquals(0, wheel.pixels(Float.NaN));
        assertEquals(0, new GdxCefWheel().pixels(1f / 128));
        assertEquals(-1, wheel.pixels(1f / 128));
        wheel.reset();
        assertEquals(0, wheel.pixels(1f / 128));
        assertEquals(0, wheel.pixels(-1f / 128));
    }
}
