/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.MathUtils;
import java.util.Arrays;

/** Table-space geometry shared by the pot and the player's physical stack. */
final class GdxTableChipRack {
    private static final float CHIP_DIAMETER_MM = 39f;
    private static final float CHIP_THICKNESS_MM = 3.3f;
    private static final float CARD_WIDTH_MM = 63f;
    private static final float CENTRE_PITCH = 1.15f;
    private static final float COMPACT_DEPTH_PITCH = 1.01f;
    static final int CHIPS_PER_PILE = 10;

    private GdxTableChipRack() {}

    static float diameter(float cardWidth) {
        return cardWidth * CHIP_DIAMETER_MM / CARD_WIDTH_MM;
    }

    static float thickness(float diameter) {
        return diameter * CHIP_THICKNESS_MM / CHIP_DIAMETER_MM;
    }

    static float gravity(float diameter) {
        return 9810f * diameter / CHIP_DIAMETER_MM;
    }

    static float halfFootprint(float diameter) {
        return (CENTRE_PITCH + 1f) * diameter * .5f;
    }

    static boolean localLeft(int slot) {
        return slot % GdxTableChipSlots.LOCAL_SLOTS_PER_ROW < GdxTableChipSlots.LOCAL_COLUMNS_PER_SIDE;
    }

    static float localX(int slot, float diameter, float bank) {
        boolean left = localLeft(slot);
        boolean outer = ((slot & 1) == 0) == left;
        float offset = ((outer ? .5f : -.5f) * CENTRE_PITCH + .06f) * diameter;
        return (left ? -1f : 1f) * (bank + offset);
    }

    static float localOffsetY(int slot, float diameter, float viewportHeight) {
        return localRowOffsetY(slot / GdxTableChipSlots.LOCAL_SLOTS_PER_ROW, diameter, viewportHeight);
    }

    static float localRowOffsetY(int row, float diameter, float viewportHeight) {
        float pitch = MathUtils.lerp(COMPACT_DEPTH_PITCH, CENTRE_PITCH, extraRackDepth(viewportHeight));
        return ((row - 1) * pitch + .18f) * diameter;
    }

    private static float extraRackDepth(float viewportHeight) {
        return MathUtils.clamp((viewportHeight - 1080f) / 110f, 0f, 1f);
    }

    static float localDepthSway(float viewportHeight) {
        // Two adjacent towers must still clear each other at peak impact.
        return MathUtils.lerp(.10f, 1f, extraRackDepth(viewportHeight));
    }

    static float initialLanding(int count, int column, int index, long seed) {
        float stagger = (GdxChipDenominations.COLUMN_COUNT - 1 - column) * .024f;
        float jitter = GdxTableChipFlight.variation(
                GdxTableChipFlight.tossSeed(seed, index, column), 0);
        // Each chip has its own interval, so the lower layers always land first.
        return .35f + stagger + .56f * ((index + .18f + .64f * jitter) / count);
    }

    static float fallDuration(long seed, int color) {
        return .29f + .055f * GdxTableChipFlight.variation(
                GdxTableChipFlight.tossSeed(seed, -1, color), 0);
    }

    static int initialCount(int count, int column, float progress, long seed) {
        int low = 0, high = count;
        while (low < high) {
            int mid = low + (high - low) / 2;
            if (progress >= initialLanding(count, column, mid, seed)) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    static final class Impact {
        private static final float DECAY = 19f;
        private static final float FREQUENCY = 38f;
        private static final float MAX_SWAY = .048f;
        private long sampledAt;
        private float x, y, vx, vy, scale;
        private boolean moving;
        private Slide[] slides;
        private boolean sliding;

        /** The new layer carries its own horizontal momentum, independently of
         * the small reaction shared by the whole pile. Positions are in diameters. */
        private static final class Slide {
            long contact;
            float dx, dy, weight;

            boolean sample(long now) {
                float t = (now - contact) * 1e-9f;
                if (t >= .18f) {
                    weight = 0f;
                    return false;
                }
                // Damped oscillator with a small incoming velocity. Fade the
                // subpixel tail before the rack is allowed to compact.
                float tail = MathUtils.clamp((.18f - t) / .05f, 0f, 1f);
                weight = (float) Math.exp(-24f * t) * (MathUtils.cos(36f * t) + 2f * MathUtils.sin(36f * t))
                        * tail * tail * (3f - 2f * tail);
                return true;
            }
        }

        void land(int level, long contact, long now, float dx, float dy) {
            if (level <= 0 || now - contact >= 180_000_000L || dx == 0f && dy == 0f) return;
            if (slides == null) slides = new Slide[Math.max(CHIPS_PER_PILE, level + 1)];
            if (level >= slides.length) slides = Arrays.copyOf(slides, level * 2);
            if (slides[level] == null) slides[level] = new Slide();
            Slide s = slides[level];
            s.contact = contact;
            s.dx = dx;
            s.dy = dy;
            sliding |= s.sample(now);
        }

        private Slide slide(int level) {
            return sliding && level >= 0 && level < slides.length ? slides[level] : null;
        }

        void advance(long frameNanos) {
            if (sliding) {
                sliding = false;
                for (Slide s : slides) {
                    if (s != null) sliding |= s.sample(frameNanos);
                }
            }
            if (!moving) return;
            float seconds = (frameNanos - sampledAt) / 1_000_000_000f;
            if (seconds <= 0f) return;
            sampledAt = frameNanos;
            if (seconds >= .4f) {
                settle();
                return;
            }
            float damping = (float) Math.exp(-DECAY * seconds);
            float cos = (float) Math.cos(FREQUENCY * seconds);
            float sin = (float) Math.sin(FREQUENCY * seconds);
            float bx = (vx + DECAY * x) / FREQUENCY;
            float by = (vy + DECAY * y) / FREQUENCY;
            float waveX = x * cos + bx * sin, waveY = y * cos + by * sin;
            vx = damping * (FREQUENCY * (bx * cos - x * sin) - DECAY * waveX);
            vy = damping * (FREQUENCY * (by * cos - y * sin) - DECAY * waveY);
            x = damping * waveX;
            y = damping * waveY;
            scale = Math.min(1f, MAX_SWAY / Math.max(MAX_SWAY, (float) Math.hypot(x, y)));
            if (Math.abs(x) + Math.abs(y) < .0001f && Math.abs(vx) + Math.abs(vy) < .005f) settle();
        }

        void kick(long frameNanos, long seed) {
            advance(frameNanos);
            sampledAt = frameNanos;
            moving = true;
            float angle = MathUtils.PI2 * GdxTableChipFlight.variation(seed, 0);
            float strength = 2.3f + 2.6f * GdxTableChipFlight.variation(seed, 16);
            vx += MathUtils.cos(angle) * strength;
            vy += MathUtils.sin(angle) * strength;
            float limit = 5.3f / Math.max(5.3f, (float) Math.hypot(vx, vy));
            vx *= limit;
            vy *= limit;
        }

        private void settle() {
            moving = false;
            x = y = vx = vy = scale = 0f;
        }

        boolean moving() {
            return moving || sliding;
        }

        private static float levelSway(int level) {
            return .62f + .38f * Math.min(1f, level / 4f);
        }

        float offsetX(int level, float diameter) {
            Slide s = slide(level);
            return x * scale * diameter * levelSway(level) + (s == null ? 0f : diameter * s.dx * s.weight);
        }

        float offsetY(int level, float diameter) {
            return offsetY(level, diameter, 1f);
        }

        float offsetY(int level, float diameter, float depthSway) {
            Slide s = slide(level);
            return y * scale * diameter * levelSway(level) * depthSway
                    + (s == null ? 0f : diameter * s.dy * s.weight);
        }
    }
}
