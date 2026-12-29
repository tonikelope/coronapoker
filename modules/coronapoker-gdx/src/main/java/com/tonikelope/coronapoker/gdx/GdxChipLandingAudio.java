package com.tonikelope.coronapoker.gdx;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** One audible stream for overlapping chip flights at the same table. */
final class GdxChipLandingAudio {

    private static final int LARGE_GROUP_SIZE = 10;
    private static final long NEW_DROP_NANOS = 350_000_000L;
    private static final long MIN_ACCENT_NANOS = 75_000_000L;
    private static final String[] ROLLS = {
        "misc/chip_roll_1.wav", "misc/chip_roll_2.wav",
        "misc/chip_roll_3.wav", "misc/chip_roll_4.wav"
    };

    static final List<String> SAMPLES = List.of(
            "misc/chip_drop_felt.wav", "misc/chip_drop_wood.wav",
            "misc/chip_stack_mix.wav", "misc/chip_stack_group.wav",
            "misc/chip_settle_felt.wav", "misc/chip_settle_wood.wav", "misc/chip_settle_pile.wav",
            ROLLS[0], ROLLS[1], ROLLS[2], ROLLS[3]);

    record Cue(String resource, float volume, float pitch) {}

    static final class Transfer {
        private int landed;
        private boolean hitPile;
    }

    private long surfaceAt;
    private long pileAt;
    private long nextRollDelay;
    private boolean playedSurface;
    private int lastRoll = -1;

    Cue contact(Transfer transfer, int count, boolean onTable, String surface, long now) {
        if (count == 1) {
            return new Cue(onTable ? surface : "misc/chip_stack_mix.wav", .30f, 1f);
        }

        boolean first = ++transfer.landed == 1;
        boolean last = transfer.landed == count;
        boolean large = count >= LARGE_GROUP_SIZE;
        if (onTable && (first || !large && !transfer.hitPile)) {
            long gap = now - surfaceAt;
            if (playedSurface && gap >= 0 && gap < MIN_ACCENT_NANOS) return null;
            playedSurface = true;
            surfaceAt = now;
            if (first) return new Cue(surface, .30f, 1f);
            return settle(surface);
        }

        boolean joining = !transfer.hitPile;
        transfer.hitPile = true;
        long elapsed = now - pileAt;
        if (nextRollDelay == 0 || elapsed < 0 || elapsed >= NEW_DROP_NANOS) {
            // The opening recording has its strongest cluster around 180 ms.
            pileAt = now;
            nextRollDelay = 190_000_000L;
            return large ? new Cue("misc/chip_stack_group.wav", .37f, 1f)
                    : new Cue("misc/chip_stack_group.wav", .24f, 1.08f);
        }

        // Only a real landing can extend the sound. A late render frame can
        // consume many contacts, including several winners, at the same time.
        if (last && !joining && elapsed >= MIN_ACCENT_NANOS) {
            pileAt = now;
            nextRollDelay = 115_000_000L;
            return onTable ? settle(surface) : new Cue("misc/chip_settle_pile.wav", .25f, .97f);
        }
        if (elapsed < nextRollDelay) return null;

        var random = ThreadLocalRandom.current();
        int roll = lastRoll < 0 ? random.nextInt(ROLLS.length)
                : (lastRoll + 1 + random.nextInt(ROLLS.length - 1)) % ROLLS.length;
        lastRoll = roll;
        pileAt = now;
        nextRollDelay = random.nextLong(98_000_000L, 165_000_000L);
        return new Cue(ROLLS[roll], large ? .29f : .22f, random.nextFloat(.94f, 1.06f));
    }

    private static Cue settle(String surface) {
        String sound = "misc/chip_drop_wood.wav".equals(surface)
                ? "misc/chip_settle_wood.wav" : "misc/chip_settle_felt.wav";
        return new Cue(sound, .19f, .94f);
    }
}
