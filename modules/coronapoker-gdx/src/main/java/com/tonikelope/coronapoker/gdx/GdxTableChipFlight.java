/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Quaternion;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import java.util.List;

/** Table-space toss with two exact, flat contacts and a short clearance arc. */
final class GdxTableChipFlight {
    private static final float RAMP = .24f;
    static final float TOUCHDOWN = .90f;
    private static final float MIN_STREAM_FLIGHT = .415f;
    private static final float MIN_RELEASE_GAP = .012f;

    record Contact(float x, float y, float height, float rotation) {}
    record Pile(float x, float y, float height, int slot) {
        Pile(float x, float y, float height) {
            this(x, y, height, -1);
        }
    }

    /** A shared flight time keeps later chips from catching the ones in front.
     * Reserve enough time between releases for the rims to separate. */
    record Stream(int burst, float gap, float duration) {
        static Stream action(int count, float span, float singleFlight) {
            if (count < 2) return new Stream(1, 0f, singleFlight);
            // Ten milliseconds per extra chip reaches the dense pace at 52.
            float flight = Math.max(MIN_STREAM_FLIGHT, singleFlight - .010f * (count - 1));
            return new Stream(1, (span - flight) / (count - 1), flight);
        }

        static Stream plan(int count, float span) {
            if (count < 2) return new Stream(1, 0f, Math.max(.38f, span));
            // Space out releases instead of launching a packet of discs at the
            // same instant. Only group them when the whole stream won't fit.
            span = Math.max(span, MIN_STREAM_FLIGHT + MIN_RELEASE_GAP);
            float budget = span - MIN_STREAM_FLIGHT;
            int burst = MathUtils.clamp((int) Math.ceil((count - 1) * MIN_RELEASE_GAP / budget),
                    1, Math.min(4, count - 1));
            int intervals = (count - 1) / burst;
            float duration = MathUtils.clamp(span / (1f + intervals * .20f), MIN_STREAM_FLIGHT, .78f);
            return new Stream(burst, (span - duration) / intervals, duration);
        }

        float launch(int index) {
            return (index / burst) * gap;
        }
    }

    @FunctionalInterface
    interface Projection {
        Vector3 project(float x, float y, float height);
    }

    /** Plan against the other throws once at release. The contact solver only
     * has to handle residual contacts, not create lanes after two rims meet. */
    static final class Arc {
        private static final float[] PATH_COST = {0f, .55f, 1f, 4f};
        private Contact release, landing;
        private float width, viewHeight, diameter, rise;
        private float sideX, sideY, bias, slideX, slideY;
        private long launch;
        private float duration;
        private Path path;
        private float startX, startY, screenDX, screenDY;
        private final Projection projection;

        Arc() { this(null); }

        Arc(Projection projection) {
            this.projection = projection;
        }

        boolean needsPreparation(float width, float viewHeight, float diameter) {
            return release == null || this.width != width || this.viewHeight != viewHeight || this.diameter != diameter;
        }

        void prepare(Contact from, Contact to, float width, float viewHeight, float diameter,
                List<Pile> piles, int landingSlot, long seed, long launch, float duration,
                List<Arc> traffic) {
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
            if (projection != null) {
                // The camera reuses its output vector.
                Vector3 start = projection.project(from.x, from.y, from.height);
                startX = start.x;
                startY = start.y;
                Vector3 end = projection.project(landing.x, landing.y, landing.height);
                screenDX = end.x - startX;
                screenDY = end.y - startY;
            }
            float pitch = Math.min(diameter * .71f, length * .19f) / length;
            if ((seed & 2L) == 0L) pitch = -pitch;
            // At a shallow viewing angle a high lob can hide the last part
            // of a short throw. Allow a lower parabola if the rim clears.
            float natural = naturalRise(from, landing, diameter, seed);
            float minimum = projection == null ? natural : diameter * (.86f + .13f * variation(seed, 16));
            float best = Float.POSITIVE_INFINITY;
            // Prefer a throw with constant forward velocity. Only try a
            // steeper exit/entry when a nearby stack or traffic blocks it.
            for (int pass = 0; pass < PATH_COST.length; pass++) {
                if (best <= PATH_COST[pass]) break;
                Path candidate = switch (pass) {
                    case 0 -> Path.FREE;
                    case 1 -> screenDY > 0 ? Path.SLOW_START : Path.SLOW_END;
                    case 2 -> Path.STEEP;
                    default -> Path.clearance(from, landing, diameter, piles);
                };
                if (candidate == null) break;
                for (int lane = 0; lane < 9; lane++) {
                    int offset = (lane + 1) / 2 * (lane % 2 == 0 ? 1 : -1);
                    float sx = -dy * pitch * offset, sy = dx * pitch * offset;
                    float base = Math.max(minimum, clearanceRise(from, landing, diameter,
                            piles, landingSlot, bias, sx, sy, candidate));
                    for (int layer = 0; layer < 8; layer++) {
                        float h = base + layer * diameter * .205f;
                        // Avoid trading a small clearance gain for a very high lob.
                        float excess = Math.max(0f, h / diameter - 2.7f);
                        float cost = PATH_COST[pass] + .033f * offset * offset + .055f * h / diameter
                                + .14f * Math.max(0f, natural - h) / diameter
                                + 1.1f * excess * excess;
                        if (cost >= best) {
                            if (h < natural) continue;
                            break;
                        }
                        if (projection != null) cost += screenPenalty(sx, sy, h, candidate);
                        for (int i = 0; i < traffic.size() && cost < best; i++) {
                            cost += conflict(traffic.get(i), sx, sy, h, candidate);
                        }
                        if (cost < best) {
                            best = cost;
                            sideX = sx;
                            sideY = sy;
                            rise = h;
                            path = candidate;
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

        void land(GdxTableChipRack.Impact impact, int level, long contact, long now, float depthSway) {
            // The target may be swaying after an earlier hit. Transfer that
            // difference to the spring at contact, never to the airborne path.
            impact.land(level, contact, now, slideX - impact.offsetX(level, 1f),
                    slideY - impact.offsetY(level, 1f, depthSway));
        }

        // A climbing or descending disc can appear to reverse under perspective
        // even while its centre advances on the felt. Score the actual view.
        private float screenPenalty(float sx, float sy, float h, Path path) {
            float length2 = screenDX * screenDX + screenDY * screenDY;
            float top = 0f, deficit = 0f, previous = 0f;
            for (int i = 1; i <= 24; i++) {
                float t = i / 24f;
                float a = throwTravel(t, path), s = laneEnvelope(t, a, path);
                Vector3 p = projection.project(MathUtils.lerp(release.x, landing.x, a) + sx * s,
                        MathUtils.lerp(release.y, landing.y, a) + sy * s,
                        ballisticHeight(release.height, landing.height, t, h));
                top = Math.max(top, p.y);
                float forward = (p.x - startX) * screenDX + (p.y - startY) * screenDY;
                deficit = Math.max(deficit, previous + .20f * length2 / 24f - forward);
                previous = forward;
            }
            return 10f * Math.max(0f, .56f + (top - viewHeight) / diameter)
                    + 320f * deficit / Math.max(1f, length2);
        }

        private float conflict(Arc other, float sx, float sy, float h, Path path) {
            float lead = (launch - other.launch) * 1e-9f;
            float penalty = 0f;
            // Until the rims part, the next chip out of a pile must stay
            // under its predecessor. Simultaneous releases are bottom first.
            boolean shared = Vector2.dst2(release.x, release.y, other.release.x, other.release.y)
                    < diameter * diameter;
            for (int i = 1; i < 32; i++) {
                float t = i / 32f;
                float u = Math.min(1f, (lead + duration * t) / other.duration);
                if (u < 0f) continue;
                float a = throwTravel(t, path), b = throwTravel(u, other.path);
                float s = laneEnvelope(t, a, path), r = laneEnvelope(u, b, other.path);
                float x = MathUtils.lerp(release.x, landing.x, a) + sx * s
                        - MathUtils.lerp(other.release.x, other.landing.x, b) - other.sideX * r;
                float y = MathUtils.lerp(release.y, landing.y, a) + sy * s
                        - MathUtils.lerp(other.release.y, other.landing.y, b) - other.sideY * r;
                float distance2 = (x * x + y * y) / (diameter * diameter);
                if (distance2 >= 1.10f) {
                    shared = false;
                    continue;
                }
                float vertical = ballisticHeight(release.height, landing.height, t, h)
                        - ballisticHeight(other.release.height, other.landing.height, u, other.rise);
                float gap = (shared ? (lead > 0f ? -vertical : vertical) : Math.abs(vertical)) / diameter;
                if (gap > 1.05f) continue;
                float extent = .098f + .5f * (Math.abs(MathUtils.sin(tilt(t, bias)))
                        + Math.abs(MathUtils.sin(tilt(u, other.bias))));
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

    /** The centre follows the arc independently of the chip turning end over end. */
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
        Path path = arc == null ? Path.FREE : arc.path;
        float fraction = throwTravel(t, path);
        out.x = MathUtils.lerp(from.x(), to.x(), fraction);
        out.y = MathUtils.lerp(from.y(), to.y(), fraction);
        if (arc != null) {
            float side = laneEnvelope(t, fraction, path);
            out.x += arc.sideX * side + arc.slideX * diameter * fraction;
            out.y += arc.sideY * side + arc.slideY * diameter * fraction;
        }

        float rise = arc != null ? arc.rise : Math.max(naturalRise(from, to, diameter, seed),
                clearanceRise(from, to, diameter, piles, -1, tumbleBias(seed), 0f, 0f, Path.FREE));
        out.height = ballisticHeight(from.height(), to.height(), t, rise);

        out.tumbling = true;
        // Vary how diagonally the chip flips while keeping the axis horizontal.
        float cant = .55f * (variation(seed, 48) - .5f) + .06f * MathUtils.clamp(lane, -3f, 3f);
        float cos = MathUtils.cos(cant), sin = MathUtils.sin(cant);
        out.axisX = (dy * cos + dx * sin) / length;
        out.axisZ = (dx * cos - dy * sin) / length;
        float angle = tilt(t, tumbleBias(seed));
        out.tumbleAngle = (seed & 1L) == 0L ? -angle : angle;
        float facingDelta = MathUtils.atan2(MathUtils.sin(to.rotation() - from.rotation()),
                MathUtils.cos(to.rotation() - from.rotation()));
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

    private static float naturalRise(Contact from, Contact to, float diameter, long seed) {
        float length = Math.max(1f, (float) Math.hypot(to.x() - from.x(), to.y() - from.y()));
        return diameter * (.94f + .30f * variation(seed, 16))
                + Math.min(length, diameter * 8f) * .078f;
    }

    private static float tumbleBias(long seed) {
        return .23f * (variation(seed, 32) - .5f);
    }

    private static float clearanceRise(Contact from, Contact to, float diameter,
            List<Pile> piles, int landingSlot, float tumbleBias, float sideX, float sideY, Path path) {
        // The swept disc has to clear the piles it actually crosses. Compute
        // one launch height for the entire parabola, instead of lifting the
        // chip in the middle of the flight when it reaches an obstacle.
        float collisionRadius = diameter * 1.065f;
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
            if (path == Path.LIFT || path == Path.DROP || path == Path.BOTH) {
                // Use a fraction of the real gap during the vertical lift.
                // Keep at least one full diameter between the two centres.
                radiusSquared = Math.max(diameter * diameter, radiusSquared - .012f * diameter * diameter);
            }
            for (int sample = 1; sample < 80; sample++) {
                float t = sample / 80f;
                float fraction = throwTravel(t, path);
                float side = laneEnvelope(t, fraction, path);
                float x = MathUtils.lerp(from.x(), to.x(), fraction) + sideX * side;
                float y = MathUtils.lerp(from.y(), to.y(), fraction) + sideY * side;
                float dx = x - pile.x(), dy = y - pile.y();
                if (dx * dx + dy * dy >= radiusSquared) continue;
                float angle = tilt(t, tumbleBias);
                float lip = diameter * .5f * Math.abs(MathUtils.sin(angle))
                        + halfThickness * (Math.abs(MathUtils.cos(angle)) - 1f);
                float surface = MathUtils.lerp(from.height(), to.height(), t);
                needed = Math.max(needed, (pile.height() + lip + diameter * .055f - surface) / arch(t));
            }
        }
        return needed;
    }

    private static float tilt(float t, float bias) {
        float spinProgress = .10f * t + .90f * travel(t);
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

    private enum Path {
        FREE, SLOW_START, SLOW_END, STEEP, LIFT, DROP, BOTH;

        // A short stack can sit just 1.01 diameters behind a tall one.
        // Leave or enter that narrow slot vertically instead of amplifying
        // a few millimetres of clearance into an enormous apex.
        static Path clearance(Contact from, Contact to, float diameter, List<Pile> piles) {
            boolean lift = false, drop = false;
            for (Pile p : piles) {
                lift |= blocks(p, from, diameter);
                drop |= blocks(p, to, diameter);
            }
            return lift ? (drop ? BOTH : LIFT) : (drop ? DROP : null);
        }

        private static boolean blocks(Pile p, Contact end, float diameter) {
            return p.height > end.height && !nearContact(p, end, diameter)
                    && Vector2.dst2(p.x, p.y, end.x, end.y) < 1.48f * diameter * diameter;
        }
    }

    private static float throwTravel(float t, Path path) {
        if (path == Path.FREE) return t;
        // Keep cruise speed at the end where perspective opposes the motion.
        if (path == Path.SLOW_START || path == Path.SLOW_END) {
            float u = path == Path.SLOW_START ? t : 1f - t;
            float dist = u < RAMP ? rampDistance(u, RAMP) : u - RAMP * .5f;
            float f = .14f * u + .86f * dist / (1f - RAMP * .5f);
            return path == Path.SLOW_START ? f : 1f - f;
        }
        if (path == Path.STEEP) return .14f * t + .86f * travel(t);
        float start = path == Path.DROP ? 0f : .10f;
        float end = path == Path.LIFT ? 1f : .90f;
        float u = MathUtils.clamp((t - start) / (end - start), 0f, 1f);
        return .002f * t + .998f * travel(u, .12f);
    }

    private static float laneEnvelope(float t, float fraction, Path path) {
        return path == Path.STEEP ? arch(t) * arch(t) : arch(fraction);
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
