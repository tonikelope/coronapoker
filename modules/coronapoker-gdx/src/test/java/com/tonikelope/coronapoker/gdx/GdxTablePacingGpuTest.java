/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("certification")
final class GdxTablePacingGpuTest {
    @Test void paymentPostedDuringDrawConsumesPartOfTheWaitBeforeNextFrame() {
        var config = new Lwjgl3ApplicationConfiguration();
        config.setInitialVisible(false);
        config.disableAudio(true);
        config.useVsync(false);
        config.setWindowedMode(320, 200);
        long period = 1_000_000_000L / 120;
        class Clock implements GdxWindowsFramePacer.Timer {
            long time;
            int waits;
            public long now() { return time; }
            public boolean await(long nanos) {
                waits++;
                time += nanos + GdxWindowsFramePacer.SPIN_BUDGET;
                return true;
            }
            public void close() {}
        }
        Clock clock = new Clock();
        try (var pacer = new GdxWindowsFramePacer(clock, fps -> fail("Unexpected fallback"))) {
            new Lwjgl3Application(new ApplicationAdapter() {
                int frame;
                @Override public void render() {
                    if (frame++ == 0) {
                        pacer.schedule(120);
                        clock.time += 2_000_000L;
                        Gdx.app.postRunnable(() -> clock.time += 3_000_000L);
                    } else {
                        Gdx.app.exit();
                    }
                }
            }, config);
            assertEquals(1, clock.waits);
            assertEquals(period, clock.time);
        }
    }
}
