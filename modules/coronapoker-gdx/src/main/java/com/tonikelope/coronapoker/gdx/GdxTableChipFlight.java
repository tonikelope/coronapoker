/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Quaternion;
import com.badlogic.gdx.math.Vector2;
import java.util.List;

/** Table-space toss with two exact, flat contacts and a short clearance arc. */
final class GdxTableChipFlight {
    private static final float RAMP = .24f;
    static final float TOUCHDOWN = .90f;

    record Contact(float x, float y, float height, float rotation) {}
    record Pile(float x, float y, float height, int slot) {
        Pile(float x, float y, float height) {
            this(x, y, height, -1);
        }
    }

    /** A shared flight time keeps later chips from catching the ones in front.
     * Reserve enough time between releases for the rims to separate. */
    record Stream(int burst, float gap, float duration) {
        static Stream plan(int count, float span) {
            if (count < 2) return new Stream(1, 0f, span);
            int burst = MathUtils.clamp((int) Math.ceil((count - 1) * .040f / Math.max(.04f, span - .38f)),
                    1, Math.min(4, count - 1));
            int intervals = (count - 1) / burst;
            float duration = Math.min(span * .85f,
                    MathUtils.clamp(span / (1f + intervals * .20f), .38f, .78f));
            return new Stream(burst, (span - duration) / intervals, duration);
        }

        float launch(int index) {
            return (index / burst) * gap;
        }

        boolean crowded() {
            return burst > 1 || gap > 0f && gap < .16f * duration;
        }
    }

    @FunctionalInterface
    interface ProjectY {
        float screenY(float x, float y, float height);
    }

    /** Plan against the other throws once at release. The contact solver only
     * has to handle residual contacts, not create lanes after two rims meet. */
    static final class Arc {
        private Contact release, landing;
        private float width, viewHeight, diameter, rise;
        private float sideX, sideY, bias, slideX, slideY;
        private long launch;
        private float duration;
        private boolean bank;
        private final ProjectY projection;

        Arc() { this(null); }

        Arc(ProjectY projection) {
            this.projection = projection;
        }

        boolean needsPreparation(float width, float viewHeight, float diameter) {
            return release == null || this.width != width || this.viewHeight != viewHeight || this.diameter != diameter;
        }

        void prepare(Contact from, Contact to, float width, float viewHeight, float diameter,
                List<Pile> piles, int landingSlot, long seed, long launch, float duration,
                boolean crowded, List<Arc> traffic) {
            this.width = width;
            this.viewHeight = viewHeight;
            this.diameter = diameter;
            this.launch = launch;
            this.duration = duration;
            release = from;
            bias = tumbleBias(seed);

            float dx = to.x() - from.x(), dy = to.y() - from.y();
            float length = Math.max(1f, (float) Math.hypot(dx, dy));
            planSlide(to, dx / length, dy / length, piles, landingSlot, seed);
            landing = new Contact(to.x + slideX * diameter, to.y + slideY * diameter, to.height, to.rotation);
            float pitch = Math.min(diameter * .71f, length * .19f) / length;
            if ((seed & 2L) == 0L) pitch = -pitch;
            float best = Float.POSITIVE_INFINITY;
            // Keep the full flip in open space. A flatter spinning toss fits
            // between successive chips when several leave a pile together.
            boolean tryFlip = !crowded || (seed & 12L) == 0L;
            for (int style = tryFlip ? 0 : 1; style <= 1; style++) {
                boolean flat = style != 0;
                for (int lane = 0; lane < 9; lane++) {
                    int offset = (lane + 1) / 2 * (lane % 2 == 0 ? 1 : -1);
                    float sx = -dy * pitch * offset, sy = dx * pitch * offset;
                    float base = launchRise(from, landing, diameter, piles, landingSlot, seed, sx, sy, flat);
                    for (int layer = 0; layer < 8; layer++) {
                        float h = base + layer * diameter * .205f;
                        float cost = .018f * offset * offset + .055f * h / diameter;
                        if (flat && tryFlip) cost += crowded ? .055f : .16f;
                        if (cost >= best) break;
                        if (projection != null) cost += clipping(sx, sy, h);
                        for (int i = 0; i < traffic.size() && cost < best; i++) {
                            cost += conflict(traffic.get(i), sx, sy, h, flat);
                        }
                        if (cost < best) {
                            best = cost;
                            sideX = sx;
                            sideY = sy;
                            rise = h;
                            bank = flat;
                        }
                    }
                }
            }
        }

        // Reserve half the free rim gap on each side so two neighbours
        // can settle at once. The felt itself has no magnetic centring.
        private void planSlide(Contact to, float dx, float dy, List<Pile> piles, int slot, long seed) {
            slideX = slideY = 0f;
            if (to.height <= 0f) return;
            float distance = .115f + .038f * variation(seed, 8);
            slideX = dx * distance;
            slideY = dy * distance;
            for (Pile pile : piles) {
                if (pile.slot == slot) continue;
                float x = (pile.x - to.x) / diameter, y = (pile.y - to.y) / diameter;
                float length = (float) Math.hypot(x, y);
                if (length > 1.6f || length < .1f) continue;
                x /= length;
                y /= length;
                // The existing pile sway and lateral chip jitter already
                // consume most of the gap on tightly packed rows.
                float toward = slideX * x + slideY * y;
                float room = Math.max(0f, length - 1.10f - .026f * Math.abs(x));
                float trim = toward - MathUtils.clamp(toward, -room * 2f, room * .35f);
                slideX -= trim * x;
                slideY -= trim * y;
            }
        }

        float slideX() { return slideX; }
        float slideY() { return slideY; }

        // Remote seats can be just below the top edge of the viewport.
        // Prefer a lower or inward lane before clipping the rim at the apex.
        private float clipping(float sx, float sy, float h) {
            float top = 0f;
            for (float t = .25f; t <= .75f; t += .125f) {
                float a = throwTravel(t), s = laneEnvelope(t);
                float y = projection.screenY(MathUtils.lerp(release.x, landing.x, a) + sx * s,
                        MathUtils.lerp(release.y, landing.y, a) + sy * s,
                        ballisticHeight(release.height, landing.height, t, h));
                top = Math.max(top, y);
            }
            return 10f * Math.max(0f, .56f + (top - viewHeight) / diameter);
        }

        private float conflict(Arc other, float sx, float sy, float h, boolean flat) {
            float lead = (launch - other.launch) * 1e-9f;
            float penalty = 0f;
            for (int i = 1; i < 32; i++) {
                float t = i / 32f;
                float u = Math.min(1f, (lead + duration * t) / other.duration);
                if (u < 0f) continue;
                float a = throwTravel(t), b = throwTravel(u);
                float s = laneEnvelope(t), r = laneEnvelope(u);
                float x = MathUtils.lerp(release.x, landing.x, a) + sx * s
                        - MathUtils.lerp(other.release.x, other.landing.x, b) - other.sideX * r;
                float y = MathUtils.lerp(release.y, landing.y, a) + sy * s
                        - MathUtils.lerp(other.release.y, other.landing.y, b) - other.sideY * r;
                float distance2 = (x * x + y * y) / (diameter * diameter);
                if (distance2 >= 1.10f) continue;
                float vertical = ballisticHeight(release.height, landing.height, t, h)
                        - ballisticHeight(other.release.height, other.landing.height, u, other.rise);
                float gap = (launch == other.launch && distance2 < 1f ? vertical : Math.abs(vertical)) / diameter;
                if (gap > 1.05f) continue;
                float extent = .098f + .5f * (Math.abs(MathUtils.sin(tilt(t, bias, flat)))
                        + Math.abs(MathUtils.sin(tilt(u, other.bias, other.bank))));
                float depth = Math.min(1.10f - distance2, extent - gap);
                if (depth > 0f) penalty += depth * 2f + .02f;
            }
            return penalty;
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

    /** A ballistic centre of mass with either a full flip or a banked spin. */
    static void sampleParabola(Pose out, Contact from, Contact to, float progress,
            float diameter, List<Pile> piles, float lane, long seed) {
        sampleParabola(out, from, to, progress, diameter, piles, lane, seed, null);
    }

    static void sampleParabola(Pose out, Contact from, Contact to, float progress,
            float diameter, List<Pile> piles, float lane, long seed, Arc arc) {
        float t = MathUtils.clamp(progress, 0f, 1f);
        if (t == 0f || t == 1f) {
            setFlatPose(out, t == 0f ? from : to);
            if (arc != null && t == 1f) {
                out.x += arc.slideX * diameter;
                out.y += arc.slideY * diameter;
            }
            return;
        }
        float dx = to.x() - from.x(), dy = to.y() - from.y();
        float length = Math.max(1f, (float) Math.hypot(dx, dy));
        // Keep tangential speed at impact. The receiving layer takes
        // over the residual horizontal motion at that exact position.
        float fraction = throwTravel(t);
        out.x = MathUtils.lerp(from.x(), to.x(), fraction);
        out.y = MathUtils.lerp(from.y(), to.y(), fraction);
        if (arc != null) {
            float side = laneEnvelope(t);
            out.x += arc.sideX * side + arc.slideX * diameter * fraction;
            out.y += arc.sideY * side + arc.slideY * diameter * fraction;
        }

        float rise = arc == null ? launchRise(from, to, diameter, piles, -1, seed, 0f, 0f, false) : arc.rise;
        out.height = ballisticHeight(from.height(), to.height(), t, rise);

        out.tumbling = true;
        // Vary how diagonally the chip flips while keeping the axis horizontal.
        float cant = .55f * (variation(seed, 48) - .5f) + .06f * MathUtils.clamp(lane, -3f, 3f);
        float cos = MathUtils.cos(cant), sin = MathUtils.sin(cant);
        out.axisX = (dy * cos + dx * sin) / length;
        out.axisZ = (dx * cos - dy * sin) / length;
        float angle = tilt(t, tumbleBias(seed), arc != null && arc.bank);
        out.tumbleAngle = (seed & 1L) == 0L ? -angle : angle;
        float facingDelta = MathUtils.atan2(MathUtils.sin(to.rotation() - from.rotation()),
                MathUtils.cos(to.rotation() - from.rotation()));
        if (arc != null && arc.bank) {
            facingDelta += (seed & 1L) == 0L ? -MathUtils.PI2 : MathUtils.PI2;
        }
        out.rotation = from.rotation() + facingDelta * t;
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
        float forward = MathUtils.clamp((x * dx + y * dy) / squared, .42f, .58f);
        float sideways = MathUtils.clamp((dx * y - dy * x) / squared, -.40f, .40f);
        out.set(fromX + dx * forward - dy * sideways, fromY + dy * forward + dx * sideways);
    }

    private static float launchRise(Contact from, Contact to, float diameter,
            List<Pile> piles, int landingSlot, long seed, float sideX, float sideY, boolean bank) {
        float length = Math.max(1f, (float) Math.hypot(to.x() - from.x(), to.y() - from.y()));
        float rise = diameter * (.94f + .30f * variation(seed, 16))
                + Math.min(length, diameter * 8f) * .078f;
        return Math.max(rise, clearanceRise(from, to, diameter, piles, landingSlot, tumbleBias(seed), sideX, sideY, bank));
    }

    private static float tumbleBias(long seed) {
        return .35f * (variation(seed, 32) - .5f);
    }

    private static float clearanceRise(Contact from, Contact to, float diameter,
            List<Pile> piles, int landingSlot, float tumbleBias, float sideX, float sideY, boolean bank) {
        // The swept disc has to clear the piles it actually crosses. Compute
        // one launch height for the entire parabola, instead of lifting the
        // chip in the middle of the flight when it reaches an obstacle.
        float collisionRadius = diameter * 1.04f;
        float minX = Math.min(from.x(), to.x()) + Math.min(sideX, 0f) - collisionRadius;
        float maxX = Math.max(from.x(), to.x()) + Math.max(sideX, 0f) + collisionRadius;
        float minY = Math.min(from.y(), to.y()) + Math.min(sideY, 0f) - collisionRadius;
        float maxY = Math.max(from.y(), to.y()) + Math.max(sideY, 0f) + collisionRadius;
        float halfThickness = GdxTableChipRack.thickness(diameter) * .5f;
        float needed = 0f;
        for (Pile pile : piles) {
            // Every sampled point lies inside the rectangular bounds of the path.
            if (landingSlot >= 0 && landingSlot == pile.slot()
                    || pile.x() < minX || pile.x() > maxX || pile.y() < minY || pile.y() > maxY
                    || MathUtils.isEqual(pile.height(), 0f)
                    || nearContact(pile, from, diameter)
                    || nearContact(pile, to, diameter)) continue;
            // Compact rows can be only 1.01 diameters apart. Padding must
            // not turn a clean departure away from a neighbour into a wall.
            float radiusSquared = Math.min(collisionRadius * collisionRadius,
                    Math.min(Vector2.dst2(from.x, from.y, pile.x, pile.y),
                            Vector2.dst2(to.x, to.y, pile.x, pile.y)));
            for (int sample = 1; sample < 64; sample++) {
                float t = sample / 64f;
                float fraction = throwTravel(t);
                float side = laneEnvelope(t);
                float x = MathUtils.lerp(from.x(), to.x(), fraction) + sideX * side;
                float y = MathUtils.lerp(from.y(), to.y(), fraction) + sideY * side;
                float dx = x - pile.x(), dy = y - pile.y();
                if (dx * dx + dy * dy >= radiusSquared) continue;
                float angle = tilt(t, tumbleBias, bank);
                float lip = diameter * .5f * Math.abs(MathUtils.sin(angle))
                        + halfThickness * (Math.abs(MathUtils.cos(angle)) - 1f);
                float surface = MathUtils.lerp(from.height(), to.height(), t);
                needed = Math.max(needed, (pile.height() + lip + diameter * .035f - surface) / arch(t));
            }
        }
        return needed;
    }

    private static float tilt(float t, float bias, boolean bank) {
        if (bank) return (.068f + bias * .14f) * arch(t);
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

    static float followPile(float progress) {
        return smooth(MathUtils.clamp((progress - .78f) / .22f, 0f, 1f));
    }

    private static float throwTravel(float t) {
        // A nonzero tangent at both ends, with most of the distance
        // covered at cruise speed once clear of the two racks.
        return .14f * t + .86f * travel(t, .26f);
    }

    private static float laneEnvelope(float t) {
        return arch(t) * (.10f + .90f * arch(t));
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
