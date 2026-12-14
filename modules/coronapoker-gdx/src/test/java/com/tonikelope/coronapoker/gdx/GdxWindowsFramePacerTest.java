/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Gdx;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class GdxWindowsFramePacerTest {
    private static final long PERIOD = 1_000_000_000L / 120;
    private static final long MARGIN = GdxWindowsFramePacer.SPIN_BUDGET;

    private final Application previous = Gdx.app;
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private final List<Integer> restored = new ArrayList<>();
    private final List<Long> waits = new ArrayList<>();
    private long time;
    private long extra;
    private long tick;
    private int releases;
    private boolean failed;
    private final GdxWindowsFramePacer pacer = new GdxWindowsFramePacer(new GdxWindowsFramePacer.Timer() {
        @Override public long now() {
            long t = time;
            time += tick;
            return t;
        }
        @Override public boolean await(long nanos) {
            waits.add(nanos);
            time += nanos + MARGIN + extra;
            return !failed;
        }
        @Override public void close() { releases++; }
    }, restored::add);

    @BeforeEach void setUp() {
        Gdx.app = (Application) Proxy.newProxyInstance(Application.class.getClassLoader(),
                new Class<?>[]{Application.class}, (proxy, method, args) -> {
                    assertEquals("postRunnable", method.getName());
                    queue.add((Runnable) args[0]);
                    return null;
                });
    }

    @AfterEach void tearDown() {
        Gdx.app = previous;
        pacer.close();
    }

    @Test void swapAndRenderingCountTowardsTheDeadlineAndOnlyOneWaitIsQueued() {
        pacer.schedule(120);
        time += 2_000_000;
        pacer.schedule(120);
        time += 3_000_000;
        assertEquals(1, queue.size());
        queue.remove().run();
        assertEquals(List.of(PERIOD - 5_000_000 - MARGIN), waits);
        assertEquals(PERIOD, time);
    }

    @Test void lobbySwapLetsTheFirstTableDrawUseTheRemainingFrameTime() {
        pacer.schedule(120);
        time += 1_000_000;
        pacer.deferWaitUntilDrawn(false, 120);
        queue.remove().run();
        assertTrue(waits.isEmpty());
        pacer.schedule(120);
        time += 4_000_000;
        pacer.finishEarlyFrame();
        assertEquals(PERIOD, time);
        pacer.finishEarlyFrame();
        queue.remove().run();
        assertEquals(PERIOD * 2, time);
        assertEquals(List.of(PERIOD - 5_000_000 - MARGIN, PERIOD - MARGIN), waits);
    }

    @Test void vsyncStillLeavesTimeForTheFirstDrawWhenTheCapIsBelowRefresh() {
        pacer.schedule(120);
        time += 1_000_000;
        pacer.deferWaitUntilDrawn(true, 240);
        queue.remove().run();
        assertTrue(waits.isEmpty());
        pacer.schedule(120);
        time += 6_000_000;
        pacer.finishEarlyFrame();
        assertEquals(PERIOD, time);
        assertEquals(List.of(PERIOD - 7_000_000 - MARGIN), waits);
    }

    @Test void displayLimitedVsyncKeepsTheOrdinarySwapSchedule() {
        pacer.schedule(120);
        pacer.deferWaitUntilDrawn(true, 119);
        queue.remove().run();
        assertEquals(PERIOD, time);
        assertEquals(List.of(PERIOD - MARGIN), waits);
    }

    @Test void aSlowOpeningDoesNotWaitTwiceOrSpeedUpTheFollowingFrames() {
        pacer.schedule(120);
        pacer.deferWaitUntilDrawn(false, 120);
        queue.remove().run();
        pacer.schedule(120);
        time += PERIOD * 2;
        pacer.finishEarlyFrame();
        assertTrue(waits.isEmpty());
        queue.remove().run();
        assertEquals(PERIOD * 3, time);
        assertEquals(List.of(PERIOD - MARGIN), waits);
    }

    @Test void lateSwapSkipsTheWaitAndAStallDoesNotCauseCatchUpFrames() {
        pacer.schedule(120);
        time += 33_938_100;
        queue.remove().run();
        assertTrue(waits.isEmpty());
        pacer.schedule(120);
        queue.remove().run();
        assertEquals(List.of(PERIOD - MARGIN), waits);
    }

    @Test void smallOvershootsKeepPhaseAndLongOversleepsResetIt() {
        for (long error : new long[]{100_000, 21_834_000, 29_012_300, 0}) {
            extra = error;
            pacer.schedule(120);
            queue.remove().run();
        }
        long full = PERIOD - MARGIN;
        assertEquals(List.of(full, full - 100_000, full, full), waits);
    }

    @Test void changedRefreshReplacesAnOutstandingDeadlineEvenAcrossNanoTimeWrap() {
        time = Long.MAX_VALUE - 100;
        pacer.schedule(30);
        pacer.schedule(241);
        queue.remove().run();
        assertEquals(List.of(1_000_000_000L / 241 - MARGIN), waits);
    }

    @Test void shortTailDoesNotSleepAgain() {
        pacer.schedule(120);
        time = PERIOD - 500;
        tick = 100;
        queue.remove().run();
        assertEquals(PERIOD + tick, time);
        assertTrue(waits.isEmpty());
    }

    @Test void timerFailureRestoresTheSelectedBackendCapExactlyOnce() {
        failed = true;
        pacer.schedule(144);
        queue.remove().run();
        pacer.schedule(144);
        pacer.close();
        assertEquals(List.of(144), restored);
        assertEquals(1, releases);
        assertTrue(queue.isEmpty());
    }

    @Test void disposalCancelsTheOutstandingWait() {
        pacer.schedule(120);
        pacer.close();
        queue.remove().run();
        pacer.close();
        assertEquals(1, releases);
        assertTrue(waits.isEmpty());
        assertTrue(restored.isEmpty());
    }
}
