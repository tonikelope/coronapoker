/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

/** Fractional input for controls that can only advance by whole rows. */
final class GdxWheelSteps {
    private double remainder;

    int take(float amount) {
        if (!Float.isFinite(amount) || amount == 0f) return 0;
        if (amount * remainder < 0d) reset();
        double total = amount + remainder;
        remainder = total % 1d;
        return (int) total;
    }

    void reset() {
        remainder = 0d;
    }
}
