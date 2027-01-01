/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

/** Per-view conversion from GDX steps (positive down) to signed JCEF pixels. */
final class GdxCefWheel {
    private double remainder;

    int pixels(float steps) {
        if (!Float.isFinite(steps) || steps == 0f) return 0;
        double distance = remainder - steps * 96d;
        int pixels = (int) distance;
        remainder = distance % 1d;
        return pixels;
    }

    // GDX rectangles include their right and bottom edges. CEF pixel indices do not.
    static int coordinate(float fraction, int extent) {
        return Math.max(0, Math.min(extent - 1, Math.round(fraction * extent)));
    }

    void reset() {
        remainder = 0d;
    }
}
