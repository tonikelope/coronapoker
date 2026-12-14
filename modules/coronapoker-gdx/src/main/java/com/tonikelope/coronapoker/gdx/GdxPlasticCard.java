/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import java.util.SplittableRandom;

/** Inextensible transverse arcs with a small corner lead for a plastic card. */
final class GdxPlasticCard {

    static final float CORNER_FRACTION = 0.075f;
    static final float THICKNESS_MM = .32f;

    private GdxPlasticCard() { }

    static float thickness(float width) {
        return width * (THICKNESS_MM / 63f);
    }

    private static double angleAt(double[] angles, double position) {
        double cell = Math.max(0.0, Math.min(1.0, position)) * (angles.length - 1);
        int i = Math.min(angles.length - 2, (int) cell);
        return angles[i] + (angles[i + 1] - angles[i]) * (cell - i);
    }

    private static final float DEFAULT_SKEW = .68f;

    /** The thumb releases the edge before the body of the sheet has flattened. */
    static final class PeekMotion {
        // Damped angular frequency in rad/s. A fully lifted pair makes
        // contact in about 260 ms, without a second swing through the felt.
        private static final double RELEASE_FREQUENCY = 9.5;
        private static final double RELEASE_DECAY = 11.5;
        private static final float EDGE_RATE = 32f;
        private final Mode bend = new Mode();
        private final Mode unloaded = new Mode();

        // Presentation only. Both sheets are in one grip, including a catch
        // during their return. A drag can reach the felt without letting go.
        private final SplittableRandom gestures;
        private int lastButtonGrip = -1;
        private boolean gripping;
        private float gripSkew;

        PeekMotion() { this(new SplittableRandom()); }

        PeekMotion(SplittableRandom gestures) { this.gestures = gestures; }

        void beginDrag(float across) {
            // Catching a returning pair must not twist it mid-air. Only a
            // fresh press on a resting pair can move the point of contact.
            if (bend.position > 0f) return;
            gripping = false;
            // Positive skew lifts the left edge first in packet coordinates.
            gripSkew = across < 1f / 3f ? DEFAULT_SKEW
                    : across > 2f / 3f ? -DEFAULT_SKEW : 0f;
        }

        private void takeButtonGrip() {
            if (gripping) return;
            // Shift thumb pressure between the left, centre and right.
            // Avoid two nearly identical grips in a row without making the
            // corners alternate predictably. The lift and spring are unchanged.
            lastButtonGrip = lastButtonGrip < 0 ? gestures.nextInt(3)
                    : (lastButtonGrip + 1 + gestures.nextInt(2)) % 3;
            gripSkew = (lastButtonGrip - 1) * DEFAULT_SKEW + .24f * (gestures.nextFloat() - .5f);
            gripping = true;
        }

        float gripSkew() { return gripping ? gripSkew : DEFAULT_SKEW; }
        float lift() { return bend.position; }
        float freeEdge() { return unloaded.position; }

        void cover() {
            gripping = false;
            rest();
        }

        private void rest() {
            bend.reset();
            unloaded.reset();
        }

        void update(boolean held, float delta) {
            if (!held && bend.position == 0f) {
                gripping = false;
                return;
            }
            if (delta <= 0f) return;
            // Do not skip past first contact when resuming after a long frame.
            if (!held && delta >= Math.PI / RELEASE_FREQUENCY) {
                cover();
                return;
            }
            float dt = held ? Math.min(delta, .05f) : delta;
            if (held) {
                takeButtonGrip();
                bend.follow(1f, 12f, dt);
            } else {
                bend.release(dt);
            }
            if (bend.position > 0f) unloaded.follow(held ? 0f : 1f, EDGE_RATE, dt);
            else if (held) rest();
            else cover();
        }

        void drag(float amount, float delta) {
            float previous = bend.position;
            bend.position = MathUtils.clamp(amount, 0f, 1f);
            if (bend.position == 0f) {
                rest();
                return;
            }
            gripping = true;
            // Follow the pointer exactly. Carry a downward push into the
            // release, but never expose more of a card after a manual drag.
            bend.velocity = delta > 0f ? MathUtils.clamp((bend.position - previous) / delta, -4f, 0f) : 0f;
            unloaded.follow(0f, EDGE_RATE, delta);
        }

        private static final class Mode {
            private float position, velocity;

            void reset() { position = velocity = 0f; }

            // Critically damped response while following the thumb.
            void follow(float target, float rate, float dt) {
                float offset = position - target;
                if (dt <= 0f || (offset == 0f && velocity == 0f)) return;
                float c = velocity + rate * offset;
                float decay = (float) Math.exp(-rate * dt);
                position = target + (offset + c * dt) * decay;
                velocity = (velocity - rate * c * dt) * decay;
                if (Math.abs(position - target) < .0001f && Math.abs(velocity) < .005f) {
                    position = target;
                    velocity = 0f;
                }
            }

            // Free motion until the first contact with the felt.
            void release(float dt) {
                double w = RELEASE_FREQUENCY, rate = RELEASE_DECAY;
                double decay = Math.exp(-rate * dt);
                double cosine = Math.cos(w * dt), sine = Math.sin(w * dt) / w;
                double c = velocity + rate * position;
                velocity = (float) (decay * (velocity * cosine - (rate * c + w * w * position) * sine));
                position = (float) (decay * (position * cosine + c * sine));
            }
        }
    }

    /**
     * Inextensible sheet with a broad cylindrical bend and gently ramped
     * curvature at the contact line and grip. The profile is integrated in
     * material arc length, so lifting never scales or crops the supported
     * part of the card. The maximum curvature has a finite, broad radius.
     */
    static final class PeekShape {
        private static final int STEPS = 192;
        // Both sheets follow one developable surface. Their short edges lift
        // together while the far 20 percent remains supported.
        private static final double LENGTH = 0.80;
        private final double[] forward = new double[STEPS + 1];
        private final double[] up = new double[STEPS + 1];
        private final double[] turn = new double[STEPS + 1];
        private float amount = Float.NaN, lastFreeEdge;

        void set(float lift) { set(lift, 0f); }

        void set(float lift, float freeEdge) {
            lift = MathUtils.clamp(lift, 0f, 1f);
            if (lift == amount && freeEdge == lastFreeEdge) return;
            amount = lift;
            lastFreeEdge = freeEdge;
            if (lift < 0.00001f) return;
            double tip = Math.toRadians(155.0) * lift;
            // Initially the fingers curl just the near end. As the hand rises,
            // more of the sheet leaves the felt and takes up that curvature.
            double contact = .46 * (1.0 - lift) * (1.0 - lift);
            double ramp = .12;
            double ds = LENGTH / STEPS;
            forward[0] = up[0] = turn[0] = 0.0;
            for (int i = 1; i <= STEPS; i++) {
                double q = Math.max(0.0, (i / (double) STEPS - contact) / (1.0 - contact));
                double integrated = q < ramp ? q * q / (2.0 * ramp)
                        : q > 1.0 - ramp ? 1.0 - ramp - (1.0 - q) * (1.0 - q) / (2.0 * ramp)
                        : q - ramp * .5;
                // Releasing the near edge removes its bending moment before
                // the body of the sheet has come to rest. Taper curvature
                // towards that edge while integrating the same material length.
                double angle = tip * integrated / (1.0 - ramp);
                if (freeEdge > 0f) {
                    double s = integrated / (1.0 - ramp);
                    angle *= 1.0 - .23 * freeEdge * s * s;
                }
                double previous = turn[i - 1];
                forward[i] = forward[i - 1] + ds * .5 * (Math.cos(previous) + Math.cos(angle));
                up[i] = up[i - 1] + ds * .5 * (Math.sin(previous) + Math.sin(angle));
                turn[i] = angle;
            }
        }

        private double angleAt(float v) {
            return amount < .00001f ? 0.0 : GdxPlasticCard.angleAt(turn, (v - .20) / LENGTH);
        }

        float sample(Vector3 out, float width, float height, float u, float v) {
            return sample(out, null, width, height, u, v);
        }

        float sample(Vector3 out, Vector3 normal, float width, float height, float u, float v) {
            double x = (u - 0.5) * width;
            double z = (v - 0.5) * height;
            double distance = v - 0.20;
            if (amount < 0.00001f || distance <= 0.0) {
                out.set((float) x, 0f, (float) z);
                if (normal != null) normal.set(0f, 1f, 0f);
                return 1f;
            }
            double cell = Math.min(STEPS, distance * (STEPS / LENGTH));
            int low = Math.min(STEPS - 1, (int) cell), high = low + 1;
            double t = cell - low;
            double angle = turn[low] + (turn[high] - turn[low]) * t;
            double extra = Math.max(0.0, distance - LENGTH);
            double along = forward[low] + (forward[high] - forward[low]) * t + extra * Math.cos(angle);
            double lift = up[low] + (up[high] - up[low]) * t + extra * Math.sin(angle);
            out.set((float) x, (float) (lift * height), (float) ((along - .30) * height));
            if (normal != null) normal.set(0f, (float) Math.cos(angle), (float) -Math.sin(angle));
            return (float) (1.0 - 0.20 * Math.pow(Math.sin(angle), 2.0));
        }
    }

    /** Continues the same short-edge lift into an inextensible face-up sheet. */
    static final class UncoverShape {
        private static final int STEPS = 256;
        private final PeekShape peek = new PeekShape();
        private final double[] z = new double[STEPS + 1], y = new double[STEPS + 1];
        private final double[] angle = new double[STEPS + 1];
        private float lastLift = Float.NaN, lastTurn = Float.NaN, lastFreeEdge, lastSkew;
        private double floor;
        private float axisX, axisZ;
        private float minimumV, range, lastExtent = Float.NaN;

        void set(float lift, float turn) { set(lift, turn, .5f); }

        void set(float lift, float turn, float extent) {
            set(lift, turn, extent, 0f);
        }

        void set(float lift, float turn, float extent, float freeEdge) {
            set(lift, turn, extent, freeEdge, DEFAULT_SKEW);
        }

        void set(float lift, float turn, float extent, float freeEdge, float gripSkew) {
            if (lift == lastLift && turn == lastTurn && extent == lastExtent
                    && freeEdge == lastFreeEdge && gripSkew == lastSkew) return;
            lastSkew = gripSkew;
            lastFreeEdge = freeEdge;
            lastExtent = extent;
            minimumV = .5f - extent;
            range = 2f * extent;
            lastLift = lift;
            lastTurn = turn;
            peek.set(lift, freeEdge);
            // Thumb pressure starts off centre, then spreads along the edge.
            // Rotate the bend axis of the entire packet, never the two cards
            // independently. The supported end and the final reading angle stay put.
            double phase = Math.min(1.0, turn / .90);
            double travel = gripTravel(phase);
            double oblique = (double) gripSkew * lift * (1.0 - lift) * (1.0 - lift) * (1.0 - travel) * (1.0 - freeEdge);
            axisX = (float) -Math.sin(oblique);
            axisZ = (float) Math.cos(oblique);
            // The hand turns both cards together. Their stored peek curvature
            // relaxes as the wrist turns, while the free edge flexes more than the supported edge.
            if (turn == 0f) return;
            // The free edge describes an ellipse: it travels farther per
            // degree near the felt than when upright. Ease the wrist there.
            double pitch = Math.PI * travel - .13 * Math.sin(2.0 * Math.PI * travel);
            // Start the release at the same velocity as the grip. A held
            // peek must not straighten abruptly before the wrist starts moving.
            double grip = (1.0 - travel) * (1.0 - travel);
            double load = Math.sin(Math.PI * phase);
            double bow = Math.toRadians(65) * load * load;
            double recovery = landingFlex(phase);
            floor = 0.0;
            z[0] = -extent * Math.cos(pitch);
            y[0] = 0.0;
            for (int i = 0; i <= STEPS; i++) {
                double v = minimumV + range * i / STEPS;
                double heldAngle = peek.angleAt((float) v);
                double along = Math.max(0.0, Math.min(1.0, v));
                // Keep the average pitch while letting the free half bend more.
                double flex = along * (.70 + .30 * along) - .45;
                angle[i] = pitch + grip * heldAngle + bow * flex
                        + recovery * (along - .5);
                if (i > 0) {
                    z[i] = z[i - 1] + (Math.cos(angle[i - 1]) + Math.cos(angle[i])) * range / (2.0 * STEPS);
                    y[i] = y[i - 1] + (Math.sin(angle[i - 1]) + Math.sin(angle[i])) * range / (2.0 * STEPS);
                    floor = Math.min(floor, y[i]);
                }
            }
        }

        /** Bend a fanned pair in one frame, with x and z relative to the grip centre. */
        float samplePacket(Vector3 out, Vector3 normal, float width, float height,
                float x, float z, float layer) {
            float along = axisX * x + axisZ * z;
            float v = along / height + .5f;
            if (layer > 0f) {
                // A parallel sheet at distance d loses d*theta of arc length
                // inside a bend. Feed that much material past the contact line.
                // Subtract the support pitch so a rigid turnover causes no slip.
                double bend = lastTurn == 0f ? peek.angleAt(v)
                        : angleAt(angle, (v - minimumV) / range) - angle[0];
                v += (float) (layer * bend / height);
            }
            float light = sample(out, normal, width, height, .5f, v);
            out.mulAdd(normal, layer);
            float shift = out.z - along;
            out.set(x + axisX * shift, out.y, z + axisZ * shift);
            normal.set(axisX * normal.z, normal.y, axisZ * normal.z);
            return light;
        }

        private static double gripTravel(double phase) {
            double ramp = .09;
            if (phase < ramp) return phase * phase / (2.0 * ramp * (1.0 - ramp));
            if (phase > 1.0 - ramp) {
                double remaining = 1.0 - phase;
                return 1.0 - remaining * remaining / (2.0 * ramp * (1.0 - ramp));
            }
            return (phase - ramp * .5) / (1.0 - ramp);
        }

        float sample(Vector3 out, Vector3 outNormal, float width, float height, float u, float v) {
            if (lastTurn == 0f) return peek.sample(out, outNormal, width, height, u, v);
            float cell = MathUtils.clamp((v - minimumV) / range, 0f, 1f) * STEPS;
            int i = Math.min(STEPS - 1, (int) cell);
            double t = cell - i;
            double a = angle[i] + (angle[i + 1] - angle[i]) * t;
            double extra = v < minimumV ? v - minimumV : Math.max(0f, v - minimumV - range);
            double forward = z[i] + (z[i + 1] - z[i]) * t + extra * Math.cos(a);
            double up = y[i] + (y[i + 1] - y[i]) * t + extra * Math.sin(a) - floor;
            out.set((u - .5f) * width, (float) up * height, (float) forward * height);
            outNormal.set(0f, (float) Math.cos(a), (float) -Math.sin(a));
            return (float) (1.0 - .20 * Math.pow(Math.sin(a), 2.0));
        }
    }

    static float uncoverLift(float initial, float progress, Motion motion) {
        // A covered pair needs only a small purchase to turn. A pair
        // already lifted for a private peek starts from that exact grip.
        float gripHeight = Math.max(initial, .20f * motion.bend());
        return MathUtils.lerp(initial, gripHeight, Interpolation.smoother.apply(
                MathUtils.clamp(progress / (.73f + motion.tempo()), 0f, 1f)));
    }

    static float uncoverTurn(float initial, float progress, Motion motion) {
        float lead = (.010f + motion.tempo() * .20f) * (1f - initial);
        return MathUtils.clamp((progress - lead) / (1f - lead), 0f, 1f);
    }

    static float uncoverSeconds(float configuredFlipSeconds) {
        return configuredFlipSeconds * 0.95f;
    }

    record Motion(float tempo, float bend, float corner) { }
    static final Motion STANDARD = new Motion(0f, 1f, 0.19f);

    /** One bounded gesture per event, independent of render frame rate. */
    static Motion motion(long seed) {
        long mixed = seed + 0x9e3779b97f4a7c15L;
        mixed = (mixed ^ (mixed >>> 30)) * 0xbf58476d1ce4e5b9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94d049bb133111ebL;
        mixed ^= mixed >>> 31;
        float a = (mixed & 0xffffL) / 65535f;
        float b = ((mixed >>> 16) & 0xffffL) / 65535f;
        float c = ((mixed >>> 32) & 0xffffL) / 65535f;
        return new Motion((a - 0.5f) * 0.07f, 0.87f + 0.26f * b,
                (c < 0.5f ? -1f : 1f) * (0.14f + 0.08f * Math.abs(c * 2f - 1f)));
    }

    // The free edge keeps moving as the hand brakes. Distribute that
    // short-lived arch along the material, with zero speed at both ends.
    private static double landingFlex(double phase) {
        if (phase <= .76 || phase >= .94) return 0.0;
        double pulse = Math.sin(Math.PI * (phase - .76) / .18);
        return .145 * pulse * pulse;
    }

    /** The top sheet of an overlapping pair leads by a fraction of a turn. */
    static float pairTurn(float progress, int layer) {
        float p = MathUtils.clamp(progress, 0f, 1f);
        float weight = 4f * p * (1f - p);
        return p + (layer == 0 ? -.035f : .035f) * weight * weight;
    }

    /** A lateral turn shared by the projected 3D and overhead 2D meshes. */
    static final class CommunityTurn {
        private static final int STEPS = 96;
        private static final float RELEASED_AT = 0.91f;
        private static final double BEND_RADIANS = 0.48;
        private final double[] forward = new double[STEPS + 1];
        private final double[] lift = new double[STEPS + 1];

        private float width, height;
        private int flatDirection;
        private double sign, span, skewSin, skewCos, floor;

        void set(float width, float height, float progress, float direction, Motion motion) {
            this.width = width;
            this.height = height;
            float p = MathUtils.clamp(progress, 0f, 1f);
            flatDirection = p == 0f ? 1 : p == 1f ? -1 : 0;
            if (flatDirection != 0) return;

            p += 0.75f * motion.tempo() * (float) (Math.sin(2.0 * Math.PI * p) * Math.sin(Math.PI * p));
            float loadedAt = 0.33f + 0.38f * motion.tempo();
            double load = p < loadedAt
                    ? Interpolation.smoother.apply(p / loadedAt)
                    : 1f - Interpolation.smoother.apply(
                            MathUtils.clamp((p - loadedAt) / (RELEASED_AT - loadedAt), 0f, 1f));
            sign = Math.copySign(1.0, direction);
            double skew = -sign * (0.036 + 0.035 * motion.corner()) * load;
            skewSin = Math.sin(skew);
            skewCos = Math.cos(skew);
            span = width * skewCos + height * Math.abs(skewSin);

            // Integrate in material distance from the supported edge toward
            // the grip. The bend initially lives near the fingers and travels
            // inward as the card turns, sharing one profile across the plate.
            double spread = Interpolation.smooth.apply(
                    MathUtils.clamp((p - 0.11f) / 0.46f, 0f, 1f));
            double gripStart = 0.66 - 0.45 * spread + 0.16 * motion.corner();
            double bend = BEND_RADIANS * motion.bend() * load;
            // Take up the bend before rotating the supported edge. The grip
            // then rolls through vertical and releases into a small elastic arch.
            double pickup = p < .5f ? Math.sin(2.0 * Math.PI * p) : 0.0;
            double turn = Math.PI * Interpolation.smooth.apply(p)
                    - .11 * pickup * pickup - bend * gripCurve(0.5, gripStart);
            double recovery = landingFlex(p) * motion.bend();
            floor = 0.0;
            for (int step = 1; step <= STEPS; step++) {
                double distance = (step - 0.5) / STEPS;
                double tangent = turn + bend * gripCurve(distance, gripStart)
                        + recovery * (distance - .5);
                forward[step] = forward[step - 1] + Math.cos(tangent) / STEPS;
                lift[step] = lift[step - 1] + Math.sin(tangent) / STEPS;
                floor = Math.min(floor, lift[step]);
            }
        }

        void sample(Vector3 out, float u, float v) {
            sample(out, null, u, v);
        }

        void sample(Vector3 out, Vector3 normal, float u, float v) {
            float x = (u - 0.5f) * width;
            float z = (v - 0.5f) * height;
            if (flatDirection != 0) {
                out.set(x * flatDirection, 0f, z);
                if (normal != null) normal.set(0f, flatDirection, 0f);
                return;
            }
            double along = x * skewCos + z * skewSin;
            double across = -x * skewSin + z * skewCos;
            double index = (0.5 - sign * along / span) * STEPS;
            int cell = MathUtils.clamp((int) index, 0, STEPS - 1);
            // The source grid extends slightly beyond the physical contour.
            // Continue the edge tangent so the contour can clip the mesh.
            double fraction = index - cell;
            double distance = forward[cell] + fraction * (forward[cell + 1] - forward[cell]);
            double elevation = lift[cell] + fraction * (lift[cell + 1] - lift[cell]);
            if (normal != null) {
                // Use the same arc as the surface. Interpolate the midpoint
                // tangents so a travelling reflection crosses cells smoothly.
                int first = MathUtils.clamp((int) (index - .5), 0, STEPS - 2);
                double t = Math.max(0.0, Math.min(1.0, index - .5 - first));
                double up = (lift[first + 1] - lift[first]) * (1.0 - t)
                        + (lift[first + 2] - lift[first + 1]) * t;
                double alongEdge = (forward[first + 1] - forward[first]) * (1.0 - t)
                        + (forward[first + 2] - forward[first + 1]) * t;
                normal.set((float) (sign * skewCos * up), (float) alongEdge,
                        (float) (sign * skewSin * up)).nor();
            }
            double rotated = sign * span * (forward[STEPS / 2] - distance);
            out.set((float) (rotated * skewCos - across * skewSin),
                    (float) ((elevation - floor) * span),
                    (float) (rotated * skewSin + across * skewCos));
        }

        private static double gripCurve(double distance, double start) {
            double t = Math.max(0.0, (distance - start) / (1.0 - start));
            return t * t * (3.0 - 2.0 * t);
        }
    }

    static void flight(Vector3 out, float width, float height, float u, float v, float progress) {
        flight(out, width, height, u, v, progress, 1f);
    }

    static void flight(Vector3 out, float width, float height, float u, float v,
            float progress, float bendScale) {
        double pulse = Math.sin(Math.PI * progress);
        double bend = 0.10 * bendScale * pulse * pulse;
        if (Math.abs(bend) < 0.0001f) {
            out.set((u - 0.5f) * width, 0f, (v - 0.5f) * height);
            return;
        }
        double radius = height / bend;
        double angle = (v - 0.5f) * bend;
        out.set((u - 0.5f) * width, (float) (radius * (1.0 - Math.cos(angle))),
                (float) (radius * Math.sin(angle)));
    }
}
