/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

/** Advance once with the screen's bounded delta. Round only when sampling the clock. */
final class GdxAnimationClock {
    private double seconds;

    float advance(float delta) {
        seconds += delta;
        return (float) seconds;
    }

    /** Wrap before conversion so each step remains visible during long sessions. */
    float phase(double speed, double period) {
        return (float) ((seconds * speed) % period);
    }

    float pingPong(float speed) {
        float phase = phase(speed, 2d);
        return phase <= 1f ? phase : 2f - phase;
    }
}
