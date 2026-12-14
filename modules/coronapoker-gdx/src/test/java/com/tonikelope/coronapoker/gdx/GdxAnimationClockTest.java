/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class GdxAnimationClockTest {
    @Test
    void longSessionsPreserveTheSumOfTheActualFrameDeltas() {
        for (int fps : new int[]{60, 120, 144, 240, 250}) {
            var clock = new GdxAnimationClock();
            int frames = 4 * 3600 * fps;
            float delta = 1f / fps;
            for (int i = 0; i < frames; i++) clock.advance(delta);
            assertEquals((float) ((double) frames * delta), clock.advance(0f), .001f);
        }
    }

    @Test
    void progressBarsKeepMovingAfterHoursAndReverseContinuously() {
        var clock = new GdxAnimationClock();
        clock.advance(32768f);
        float dt = 1f / 360f;
        for (int i = 1; i <= 720; i++) {
            clock.advance(dt);
            assertEquals(Math.min(i, 720 - i) / 360f, clock.pingPong(1f), .000001f);
            assertEquals((float) (((32768d + i * (double) dt) * .48) % 1d),
                    clock.phase(.48, 1d), .000001f);
        }
    }
}
