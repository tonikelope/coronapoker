/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker;

import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

import static com.tonikelope.coronapoker.TerminalRabbitWindow.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

class TerminalRabbitWindowTest {

    @Test
    void windowBindsToHandAndKeepsItsInitialPlan() throws InterruptedException {
        byte[] hand = new byte[CanonicalActionRecord.HAND_ID_BYTES];
        TerminalRabbitWindow window = new TerminalRabbitWindow(hand);
        hand[0] = 1;

        assertTrue(window.matches(new byte[hand.length]));
        assertFalse(window.matches(hand));
        assertNull(window.awaitPlan(0L, () -> false));
        assertThrows(IllegalStateException.class, () -> window.acceptPhase(OPEN));
        assertThrows(IllegalStateException.class, () -> window.acceptReady("Ana"));

        window.acceptPhase(PREPARE);
        window.acceptPhase(PREPARE);
        window.acceptReady("Ana");
        assertTrue(window.awaitReady(Set.of("Ana"), 0L, () -> false));
        assertFalse(window.awaitReady(Set.of("Ana", "Bo"), 0L, () -> false));
        assertThrows(IllegalStateException.class, () -> window.acceptPhase(SEALED));

        window.acceptPhase(OPEN);
        window.acceptPhase(SEALED);
        window.acceptPhase(SEALED);
        window.acceptReady("Ana");
        assertThrows(IllegalStateException.class, () -> window.acceptReady("Bo"));
        assertThrows(IllegalStateException.class, () -> window.acceptPhase(OPEN));
        assertEquals(SEALED, window.phase());
        assertEquals(PREPARE, window.awaitPlan(0L, () -> false));
        assertTrue(window.awaitPhase(OPEN, 0L, () -> false));
    }

    @Test
    void normalAndFinalPlansAreTerminal() throws InterruptedException {
        for (var plan : Set.of(NORMAL, FINAL)) {
            TerminalRabbitWindow window = new TerminalRabbitWindow(
                    new byte[CanonicalActionRecord.HAND_ID_BYTES]);
            window.acceptPhase(plan);
            window.acceptPhase(plan);
            assertEquals(plan, window.awaitPlan(0L, () -> false));
            assertThrows(IllegalStateException.class, () -> window.acceptPhase(PREPARE));
        }
    }

    @Test
    void wakesForReadyAndPollsCancellationWithoutAnotherFrame() throws Exception {
        TerminalRabbitWindow window = new TerminalRabbitWindow(
                new byte[CanonicalActionRecord.HAND_ID_BYTES]);
        window.acceptPhase(PREPARE);
        var executor = Executors.newSingleThreadExecutor();
        try {
            CountDownLatch waitingForReady = new CountDownLatch(1);
            var ready = executor.submit(() -> window.awaitReady(Set.of("Ana"), 60_000L, () -> {
                waitingForReady.countDown();
                return false;
            }));
            assertTrue(waitingForReady.await(5L, TimeUnit.SECONDS));
            window.acceptReady("Ana");
            assertTrue(ready.get(5L, TimeUnit.SECONDS));

            CountDownLatch waitingForOpen = new CountDownLatch(1);
            AtomicBoolean canceled = new AtomicBoolean();
            var open = executor.submit(() -> window.awaitPhase(OPEN, 60_000L, () -> {
                waitingForOpen.countDown();
                return canceled.get();
            }));
            assertTrue(waitingForOpen.await(5L, TimeUnit.SECONDS));
            canceled.set(true);
            assertFalse(open.get(5L, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }
}
