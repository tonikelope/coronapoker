/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import java.util.function.IntConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.windows.Kernel32;

/** Single render-thread deadline, between LWJGL's swap/event poll and the next frame. */
final class GdxWindowsFramePacer implements Runnable, AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(GdxWindowsFramePacer.class.getName());
    // On Windows a high-resolution wait can still round up by about half a millisecond.
    static final long SPIN_BUDGET = 600_000L;

    interface Timer {
        default long now() { return System.nanoTime(); }
        boolean await(long nanos);
        void close();
    }

    private final Timer timer;
    private final IntConsumer restoreBackend;
    private int fps;
    private long deadline;
    private boolean queued;
    private boolean deferWait;
    private boolean drawingEarly;
    private boolean closed;

    // The application queue runs after swap. A task posted during the
    // draw (payout, lobby update, etc.) may still be behind us in it.
    // The window queue runs after those tasks and before input and the
    // next graphics timestamp. Bridge the queues so create/resize cannot
    // trigger a wait before the first swap. Reuse one callback per pacer.
    private final Runnable afterSwap = () -> {
        if (closed) return;
        if (Gdx.app instanceof Lwjgl3Application && Gdx.graphics instanceof Lwjgl3Graphics graphics) {
            graphics.getWindow().postRunnable(this);
        } else {
            run();
        }
    };

    static GdxWindowsFramePacer tryCreate(IntConsumer restoreBackend) {
        if (!(Gdx.app instanceof Lwjgl3Application) || !Gdx.graphics.isContinuousRendering()
                || !System.getProperty("os.name", "").startsWith("Windows")
                || org.lwjgl.system.Pointer.POINTER_SIZE != Long.BYTES) return null;
        try {
            var timer = new WindowsTimer();
            return timer.handle == 0 ? null : new GdxWindowsFramePacer(timer, restoreBackend);
        } catch (RuntimeException | LinkageError unavailable) {
            LOGGER.log(Level.FINE, "Using the LWJGL frame limiter", unavailable);
            return null;
        }
    }

    GdxWindowsFramePacer(Timer timer, IntConsumer restoreBackend) {
        this.timer = timer;
        this.restoreBackend = restoreBackend;
    }

    void schedule(int target) {
        if (closed) return;
        if (fps != target) {
            fps = target;
            deadline = timer.now() + period();
        }
        // Creation, resize and render can all happen in a single backend iteration.
        if (!queued) {
            queued = true;
            Gdx.app.postRunnable(afterSwap);
        }
    }

    private long period() {
        return 1_000_000_000L / fps;
    }

    // Move one wait across the first table draw, never across its swap.
    void deferWaitUntilDrawn(boolean vsync, int refreshRate) {
        // With a cap below refresh the software timer still owns the
        // deadline, even when the display also synchronizes its swaps.
        if (queued && (!vsync || fps < refreshRate)) deferWait = true;
    }

    void finishEarlyFrame() {
        if (!drawingEarly || closed) return;
        drawingEarly = false;
        awaitDeadline();
    }

    @Override public void run() {
        if (closed || !queued) return;
        queued = false;
        if (deferWait) {
            deferWait = false;
            drawingEarly = true;
            return;
        }
        awaitDeadline();
    }

    private void awaitDeadline() {
        long now = timer.now();
        long remaining = deadline - now;
        if (remaining > SPIN_BUDGET) {
            if (!timer.await(remaining - SPIN_BUDGET)) {
                close();
                restoreBackend.accept(fps);
                return;
            }
            now = timer.now();
        }
        while (deadline - now > 0) {
            Thread.onSpinWait();
            now = timer.now();
        }
        // Keep phase for ordinary jitter. After a stall, avoid a burst of catch-up frames.
        long interval = period();
        deadline = (now - deadline >= interval / 2 ? now : deadline) + interval;
    }

    @Override public void close() {
        if (!closed) {
            closed = true;
            timer.close();
        }
    }

    /** Win64, one unnamed auto-reset timer. No changes to the system timer resolution. */
    private static final class WindowsTimer implements Timer {
        private static final int HIGH_RESOLUTION = 0x2;
        private static final int ACCESS = 0x00100000 | 0x0002; // SYNCHRONIZE | TIMER_MODIFY_STATE
        private final long set = function("SetWaitableTimer");
        private final long wait = function("WaitForSingleObject");
        private final long close = function("CloseHandle");
        private final long handle = JNI.invokePPP(0L, 0L, HIGH_RESOLUTION, ACCESS,
                function("CreateWaitableTimerExW"));

        private static long function(String name) {
            long address = Kernel32.getLibrary().getFunctionAddress(name);
            if (address == 0) throw new UnsatisfiedLinkError(name);
            return address;
        }

        @Override public boolean await(long nanos) {
            try (var stack = MemoryStack.stackPush()) {
                long due = stack.nmalloc(Long.BYTES, Long.BYTES);
                // Negative LARGE_INTEGER is relative, in 100 ns units. No period, APC or resume.
                MemoryUtil.memPutLong(due, -Math.max(1L, nanos / 100L));
                if (JNI.invokePPPPI(handle, due, 0, 0L, 0L, 0, set) == 0) return false;
                int timeoutMs = (int) (nanos / 1_000_000L) + 3;
                return JNI.invokePI(handle, timeoutMs, wait) == 0; // WAIT_OBJECT_0
            }
        }

        @Override public void close() {
            JNI.invokePI(handle, close);
        }
    }
}
