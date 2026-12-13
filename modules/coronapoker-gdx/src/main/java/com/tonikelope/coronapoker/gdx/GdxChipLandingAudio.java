package com.tonikelope.coronapoker.gdx;

/** Chooses the audible contacts in one chip transfer. */
final class GdxChipLandingAudio {

    private static final int LARGE_GROUP_SIZE = 10;
    private static final long SETTLING_GAP_NANOS = 140_000_000L;

    enum Cue {
        SILENT, SURFACE, PILE, SMALL_GROUP, LARGE_GROUP, SOFT_SURFACE, SETTLE, LAST_SETTLE
    }

    private int landed;
    private boolean surfacePlayed;
    private boolean groupPlayed;
    private boolean settled;
    private long lastGroupCueNanos;

    Cue contact(int chipCount, boolean onSurface, long frameNanos) {
        landed++;
        if (chipCount == 1) return onSurface ? Cue.SURFACE : Cue.PILE;

        boolean large = chipCount >= LARGE_GROUP_SIZE;
        if (onSurface && !surfacePlayed && landed <= 2) {
            surfacePlayed = true;
            return Cue.SURFACE;
        }
        if (!groupPlayed && (!onSurface || large)) {
            lastGroupCueNanos = frameNanos;
            groupPlayed = true;
            return large ? Cue.LARGE_GROUP : Cue.SMALL_GROUP;
        }
        if (!groupPlayed) return landed == chipCount ? Cue.SOFT_SURFACE : Cue.SILENT;
        if (!large || frameNanos - lastGroupCueNanos < SETTLING_GAP_NANOS) return Cue.SILENT;
        if (landed == chipCount) return Cue.LAST_SETTLE;
        if (!settled && landed >= (chipCount * 2L + 2) / 3) {
            settled = true;
            lastGroupCueNanos = frameNanos;
            return Cue.SETTLE;
        }
        return Cue.SILENT;
    }
}
