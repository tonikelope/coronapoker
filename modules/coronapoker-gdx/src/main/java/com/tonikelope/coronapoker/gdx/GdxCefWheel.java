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

    void reset() {
        remainder = 0d;
    }
}
