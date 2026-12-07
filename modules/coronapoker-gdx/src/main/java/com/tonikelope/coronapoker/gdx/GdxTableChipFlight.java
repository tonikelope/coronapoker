/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Quaternion;
import com.badlogic.gdx.math.Vector2;
import java.util.List;

/** Table-space toss with two exact, flat contacts and a short clearance arc. */
final class GdxTableChipFlight {
    private static final float RAMP = .24f;
    private static final float THROW_RAMP = .16f;
    static final float TOUCHDOWN = .90f;

    record Contact(float x, float y, float height, float rotation) {}
    record Pile(float x, float y, float height, int slot) {
        Pile(float x, float y, float height) {
            this(x, y, height, -1);
        }
    }

    /** A chip keeps the clearance and release point it had on takeoff. */
    static final class Arc {
        private Contact release;
        private float width, viewHeight, diameter, rise;
        private float sideX, sideY;

        boolean needsPreparation(float width, float viewHeight, float diameter) {
            return release == null || this.width != width || this.viewHeight != viewHeight || this.diameter != diameter;
        }

        void prepare(Contact from, Contact to, float width, float viewHeight, float diameter,
                List<Pile> piles, int landingSlot, long seed, float lane, float riseOffset) {
            this.width = width;
            this.viewHeight = viewHeight;
            this.diameter = diameter;
            release = from;
            float dx = to.x() - from.x(), dy = to.y() - from.y();
            float length = Math.max(1f, (float) Math.hypot(dx, dy));
            float spread = lane * diameter * .98f / length;
            sideX = -dy * spread;
            sideY = dx * spread;
            rise = launchRise(from, to, diameter, piles, landingSlot, seed, sideX, sideY) + diameter * riseOffset;
        }

        Contact release() {
            return release;
        }
    }

    static final class Pose {
        float x, y, height, rotation, pitch, roll;
        boolean tumbling;
        float axisX, axisZ, tumbleAngle;

        void attitude(Quaternion out) {
            if (tumbling) out.setFromAxisRad(axisX, 0f, axisZ, tumbleAngle);
            else out.setEulerAnglesRad(0f, pitch, roll);
        }

        float centerHeight(float radius, float halfThickness, float normalY) {
            if (tumbling) return height + halfThickness;
            float upright = Math.abs(normalY);
            return height + radius * (float) Math.sqrt(Math.max(0f, 1f - upright * upright))
                    + halfThickness * upright;
        }
    }

    private GdxTableChipFlight() {}

    /** Mix the start time and chip identity so the throw stays fixed throughout its animation. */
    static long tossSeed(long startedAt, int chipIndex, int color) {
        long seed = startedAt ^ ((long) chipIndex << 32) ^ color;
        seed = (seed ^ (seed >>> 30)) * 0xbf58476d1ce4e5b9L;
        seed = (seed ^ (seed >>> 27)) * 0x94d049bb133111ebL;
        return seed ^ (seed >>> 31);
    }

    static float variation(long seed, int shift) {
        return ((seed >>> shift) & 0xffffL) / 65535f;
    }

    static void sampleInitialDrop(Pose out, Contact to, float progress, float diameter,
            float flightSeconds, long seed) {
        setFlatPose(out, to);
        float t = MathUtils.clamp(progress, 0f, 1f);
        float remaining = 1f - t;
        // A 39 mm chip establishes the scale. Release from rest under 9.81 m/s².
        float dropHeight = .5f * GdxTableChipRack.gravity(diameter) * flightSeconds * flightSeconds;
        out.height += dropHeight * (1f - t * t);
        out.x += diameter * .04f * (variation(seed, 0) - .5f) * remaining;
        out.y += diameter * .04f * (variation(seed, 16) - .5f) * remaining;
        out.rotation += (variation(seed, 32) - .5f) * 3.6f * remaining;
    }

    static void sampleThrow(Pose out, Contact from, Contact to, float progress,
            float diameter, List<Pile> piles, float lane, long seed) {
        sampleThrow(out, from, to, progress, diameter, piles, lane, seed, null);
    }

    static void sampleThrow(Pose out, Contact from, Contact to, float progress,
            float diameter, List<Pile> piles, float lane, long seed, Arc arc) {
        if (progress < TOUCHDOWN) {
            sampleParabola(out, from, to, progress / TOUCHDOWN, diameter, piles, lane, seed, arc);
            return;
        }
        setFlatPose(out, to);
        float rebound = MathUtils.clamp((progress - TOUCHDOWN) / (1f - TOUCHDOWN), 0f, 1f);
        out.height += diameter * (.035f + .020f * variation(seed, 12)) * arch(rebound);
    }

    /** A throw with a ballistic centre of mass and an end-over-end flip. */
    static void sampleParabola(Pose out, Contact from, Contact to, float progress,
            float diameter, List<Pile> piles, float lane, long seed) {
        sampleParabola(out, from, to, progress, diameter, piles, lane, seed, null);
    }

    static void sampleParabola(Pose out, Contact from, Contact to, float progress,
            float diameter, List<Pile> piles, float lane, long seed, Arc arc) {
        float t = MathUtils.clamp(progress, 0f, 1f);
        if (t == 0f || t == 1f) {
            setFlatPose(out, t == 0f ? from : to);
            return;
        }
        float dx = to.x() - from.x(), dy = to.y() - from.y();
        float length = Math.max(1f, (float) Math.hypot(dx, dy));
        // Brake along the final tangent before transferring the chip to the
        // stationary pile. End with the same centre and zero lateral speed.
        float fraction = throwTravel(t);
        float side = arc == null ? 0f : laneEnvelope(t);
        out.x = MathUtils.lerp(from.x(), to.x(), fraction) + (arc == null ? 0f : arc.sideX * side);
        out.y = MathUtils.lerp(from.y(), to.y(), fraction) + (arc == null ? 0f : arc.sideY * side);

        float rise = arc == null ? launchRise(from, to, diameter, piles, -1, seed, 0f, 0f) : arc.rise;
        out.height = ballisticHeight(from.height(), to.height(), t, rise);

        out.tumbling = true;
        // Vary how diagonally the chip flips while keeping the axis horizontal.
        float cant = .55f * (variation(seed, 48) - .5f) + .06f * MathUtils.clamp(lane, -3f, 3f);
        float cos = MathUtils.cos(cant), sin = MathUtils.sin(cant);
        out.axisX = (dy * cos + dx * sin) / length;
        out.axisZ = (dx * cos - dy * sin) / length;
        float angle = tumble(t, tumbleBias(seed));
        out.tumbleAngle = (seed & 1L) == 0L ? -angle : angle;
        float facingDelta = MathUtils.atan2(MathUtils.sin(to.rotation() - from.rotation()),
                MathUtils.cos(to.rotation() - from.rotation()));
        float yaw = 1.15f * (variation(seed, 20) - .5f) * arch(t);
        out.rotation = from.rotation() + facingDelta * t + yaw;
    }

    static float ballisticHeight(float from, float to, float progress, float rise) {
        if (progress <= 0f) return from;
        if (progress >= 1f) return to;
        return MathUtils.lerp(from, to, progress) + rise * arch(progress);
    }

    /** Keeps a screen-space Bézier moving toward its receiver while retaining its side arc. */
    static void screenControl(Vector2 out, float fromX, float fromY, float toX, float toY,
            float controlX, float controlY) {
        float dx = toX - fromX, dy = toY - fromY;
        float squared = dx * dx + dy * dy;
        if (squared <= 1f) {
            out.set((fromX + toX) * .5f, (fromY + toY) * .5f);
            return;
        }
        float x = controlX - fromX, y = controlY - fromY;
        float forward = MathUtils.clamp((x * dx + y * dy) / squared, .16f, .84f);
        float sideways = MathUtils.clamp((dx * y - dy * x) / squared, -.72f, .72f);
        out.set(fromX + dx * forward - dy * sideways, fromY + dy * forward + dx * sideways);
    }

    private static float launchRise(Contact from, Contact to, float diameter,
            List<Pile> piles, int landingSlot, long seed, float sideX, float sideY) {
        float length = Math.max(1f, (float) Math.hypot(to.x() - from.x(), to.y() - from.y()));
        float rise = diameter * (.83f + .42f * variation(seed, 16))
                + Math.min(length, diameter * 8f) * .078f;
        return Math.max(rise, clearanceRise(from, to, diameter, piles, landingSlot, tumbleBias(seed), sideX, sideY));
    }

    private static float tumbleBias(long seed) {
        return .35f * (variation(seed, 32) - .5f);
    }

    private static float clearanceRise(Contact from, Contact to, float diameter,
            List<Pile> piles, int landingSlot, float tumbleBias, float sideX, float sideY) {
        // The swept disc has to clear the piles it actually crosses. Compute
        // one launch height for the entire parabola, instead of lifting the
        // chip in the middle of the flight when it reaches an obstacle.
        float collisionRadius = diameter * 1.045f;
        float minX = Math.min(from.x(), to.x()) + Math.min(sideX, 0f) - collisionRadius;
        float maxX = Math.max(from.x(), to.x()) + Math.max(sideX, 0f) + collisionRadius;
        float minY = Math.min(from.y(), to.y()) + Math.min(sideY, 0f) - collisionRadius;
        float maxY = Math.max(from.y(), to.y()) + Math.max(sideY, 0f) + collisionRadius;
        float radiusSquared = collisionRadius * collisionRadius;
        float halfThickness = GdxTableChipRack.thickness(diameter) * .5f;
        float needed = 0f;
        for (Pile pile : piles) {
            // Every sampled point lies inside the rectangular bounds of the path.
            if (landingSlot >= 0 && landingSlot == pile.slot()
                    || pile.x() < minX || pile.x() > maxX || pile.y() < minY || pile.y() > maxY
                    || MathUtils.isEqual(pile.height(), 0f)
                    || nearContact(pile, from, diameter)
                    || nearContact(pile, to, diameter)) continue;
            for (int sample = 1; sample < 28; sample++) {
                float t = sample / 28f;
                float fraction = throwTravel(t);
                float side = laneEnvelope(t);
                float x = MathUtils.lerp(from.x(), to.x(), fraction) + sideX * side;
                float y = MathUtils.lerp(from.y(), to.y(), fraction) + sideY * side;
                float dx = x - pile.x(), dy = y - pile.y();
                if (dx * dx + dy * dy >= radiusSquared) continue;
                float angle = tumble(t, tumbleBias);
                float lip = diameter * .5f * Math.abs(MathUtils.sin(angle))
                        + halfThickness * (Math.abs(MathUtils.cos(angle)) - 1f);
                float surface = MathUtils.lerp(from.height(), to.height(), t);
                needed = Math.max(needed, (pile.height() + lip + 3f - surface) / arch(t));
            }
        }
        return needed;
    }

    private static float tumble(float t, float bias) {
        float spinProgress = travel(t, .22f);
        return MathUtils.PI2 * (spinProgress + bias * arch(spinProgress));
    }

    private static boolean nearContact(Pile pile, Contact contact, float diameter) {
        float dx = pile.x() - contact.x(), dy = pile.y() - contact.y();
        return dx * dx + dy * dy < diameter * diameter * .01f;
    }

    private static float arch(float t) {
        return 4f * t * (1f - t);
    }

    private static float throwTravel(float t) {
        float cruise = 1f / (1f - .5f * THROW_RAMP);
        if (t <= 1f - THROW_RAMP) return t * cruise;
        return 1f - rampDistance(1f - t, THROW_RAMP) * cruise;
    }

    private static float laneEnvelope(float t) {
        return smooth(Math.min(1f, t / .22f)) * smooth(Math.min(1f, (1f - t) / .30f));
    }

    static void sample(Pose out, Contact from, Contact to, float progress,
            float diameter, float clearance, float lane, float variation) {
        float t = MathUtils.clamp(progress, 0f, 1f);
        out.tumbling = false;
        if (t == 0f || t == 1f) {
            setFlatPose(out, t == 0f ? from : to);
            return;
        }

        float dx = to.x() - from.x(), dy = to.y() - from.y();
        float length = Math.max(1f, (float) Math.hypot(dx, dy));
        float travel = travel(t);
        float release = smooth(Math.min(1f, t / .17f));
        float approach = smooth(Math.min(1f, (1f - t) / .20f));
        float pathArch = MathUtils.sin(MathUtils.PI * t);
        float lateral = MathUtils.clamp(lane, -3f, 3f) * diameter * .22f
                * pathArch * pathArch;
        out.x = MathUtils.lerp(from.x(), to.x(), travel) - dy / length * lateral;
        out.y = MathUtils.lerp(from.y(), to.y(), travel) + dx / length * lateral;

        float surface = MathUtils.lerp(from.height(), to.height(), travel);
        float above = Math.max(0f, clearance - surface) * (release * approach);
        float arch = (diameter * (.20f + .09f * variation)
                + Math.min(length, diameter * 8f) * .055f) * pathArch;
        out.height = surface + above + arch;

        float delta = MathUtils.atan2(MathUtils.sin(to.rotation() - from.rotation()),
                MathUtils.cos(to.rotation() - from.rotation()));
        float spin = variation < .5f ? -MathUtils.PI2 : MathUtils.PI2;
        out.rotation = from.rotation() + delta * travel + spin * travel;

        float tilt = pathArch * pathArch;
        float nose = (.28f + .13f * variation) * MathUtils.cos(MathUtils.PI * t);
        float bank = (.13f + .10f * variation) * MathUtils.sin(MathUtils.PI * (t + variation));
        out.pitch = tilt * (nose * dy + bank * dx) / length;
        out.roll = tilt * (nose * dx - bank * dy) / length;
    }

    private static void setFlatPose(Pose out, Contact contact) {
        out.x = contact.x();
        out.y = contact.y();
        out.height = contact.height();
        out.rotation = contact.rotation();
        out.tumbling = false;
        out.tumbleAngle = 0f;
        out.pitch = 0f;
        out.roll = 0f;
    }

    /** Integrate a smooth acceleration ramp, cruise, and a mirrored brake. */
    static float travel(float t) {
        return travel(t, RAMP);
    }

    private static float travel(float t, float ramp) {
        if (t < ramp) return rampDistance(t, ramp) / (1f - ramp);
        if (t > 1f - ramp) return 1f - rampDistance(1f - t, ramp) / (1f - ramp);
        return (t - ramp * .5f) / (1f - ramp);
    }

    private static float rampDistance(float time, float duration) {
        float ramp = time / duration;
        return duration * ramp * ramp * ramp * (1f - ramp * .5f);
    }

    private static float smooth(float t) {
        return t * t * (3f - 2f * t);
    }
}
