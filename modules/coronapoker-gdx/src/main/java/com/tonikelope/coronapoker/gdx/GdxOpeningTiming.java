/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import java.util.Locale;

/** Render-to-render intervals include swap, queued work and pacing, not just GPU time. */
final class GdxOpeningTiming {
    enum Phase { LOAD, HANDOFF, TABLE, DROP, AFTER }

    private final int[] frames = new int[Phase.values().length];
    private final long[] total = new long[frames.length];
    private final long[] worst = new long[frames.length];
    private Phase previous;
    private long last;
    private long firstTable;
    private long afterDrop;
    private boolean dropping;

    boolean sample(long now, boolean loading, boolean handoff, boolean fill) {
        if (previous != null) {
            int index = previous.ordinal();
            long interval = now - last;
            frames[index]++;
            total[index] += interval;
            worst[index] = Math.max(worst[index], interval);
        }
        last = now;
        if (loading || handoff) {
            previous = handoff ? Phase.HANDOFF : Phase.LOAD;
            return false;
        }
        if (firstTable == 0) firstTable = now;
        if (fill) dropping = true;
        if (dropping && !fill && afterDrop == 0) afterDrop = now;
        previous = fill ? Phase.DROP : dropping ? Phase.AFTER : Phase.TABLE;
        return afterDrop != 0 && now - afterDrop >= 1_000_000_000L
                || now - firstTable >= 15_000_000_000L;
    }

    String summary() {
        var line = new StringBuilder("GDX opening intervals (frames/mean ms/max ms)");
        for (var phase : Phase.values()) {
            int i = phase.ordinal();
            if (frames[i] == 0) continue;
            line.append(String.format(Locale.ROOT, " %s=%d/%.2f/%.2f", phase, frames[i],
                    total[i] / 1e6 / frames[i], worst[i] / 1e6));
        }
        return line.toString();
    }
}
