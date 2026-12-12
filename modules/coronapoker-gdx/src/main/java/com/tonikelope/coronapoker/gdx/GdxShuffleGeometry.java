/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector3;

/** Finite-thickness shuffle mesh. One mesh unit is the long edge of the selected deck. */
final class GdxShuffleGeometry {

    static final int CARDS_PER_PACKET = 26;
    static final int CARDS = CARDS_PER_PACKET * 2;
    static final float FRAME_SECONDS = .02f;
    static final int FRAME_COUNT = 86;
    static final float CYCLE_SECONDS = FRAME_COUNT * FRAME_SECONDS;
    private static final int FALL_FRAMES = 5;
    private static final int RIFFLE_LANDED = CARDS - 1 + FALL_FRAMES;
    private static final float BRIDGE_CROWN_FRAME = 83f;
    private static final int BRIDGE_RELEASE_START = 84;
    private static final float BRIDGE_CARD_INTERVAL = 1.25f;
    private static final float BRIDGE_CARD_FALL = 4.25f;
    private static final float BRIDGE_LAST_LANDING =
            BRIDGE_RELEASE_START + (CARDS - 1) * BRIDGE_CARD_INTERVAL + BRIDGE_CARD_FALL;
    private static final int BRIDGE_PUSH_FRAMES = 18;
    private static final int BRIDGE_FRAMES = (int) Math.ceil(BRIDGE_LAST_LANDING) + BRIDGE_PUSH_FRAMES + 1;
    private static final float OPEN_BRIDGE_SUPPORT = .5f + spread(0);
    // At 43 degrees the lowest card lands with about 22 mm left to push.
    private static final float OPEN_BRIDGE_TURN = (float) Math.toRadians(43);
    private static final float OPEN_BRIDGE_CURVATURE = OPEN_BRIDGE_TURN / OPEN_BRIDGE_SUPPORT;
    private static final float OPEN_BRIDGE_HALF_CHORD = (float) Math.sin(OPEN_BRIDGE_TURN) / OPEN_BRIDGE_CURVATURE;
    // Over the open span, 45.6 degrees puts the crown halfway between the two bridges.
    private static final float MID_BRIDGE_TURN = (float) Math.toRadians(45.6);
    private static final float MID_BRIDGE_CURVATURE = MID_BRIDGE_TURN / OPEN_BRIDGE_SUPPORT;
    private static final float MID_BRIDGE_HALF_CHORD = (float) Math.sin(MID_BRIDGE_TURN) / MID_BRIDGE_CURVATURE;
    private static final int MID_BRIDGE_PAUSE_FRAMES = 6;
    private static final float OPENING_SPLIT_START = 3f;
    private static final float OPENING_SPLIT_END = 20f;
    private static final float OPENING_CURL_START = 22f;

    enum Motion {
        ORIGINAL("Mezcla original", 0, FRAME_COUNT),
        FULL_DECK("Mazo entero", 46, FRAME_COUNT),
        BRIDGE("Mazo entero + puente", 46, BRIDGE_FRAMES),
        OPEN_BRIDGE("Puente abierto", 46, BRIDGE_FRAMES),
        MID_BRIDGE("Puente intermedio", 46, BRIDGE_FRAMES + MID_BRIDGE_PAUSE_FRAMES);

        final String label;
        final int leadFrames;

        final int releaseFrames;

        Motion(String label, int leadFrames, int releaseFrames) {
            this.label = label;
            this.leadFrames = leadFrames;
            this.releaseFrames = releaseFrames;
        }

        float duration() {
            return (leadFrames + releaseFrames) * FRAME_SECONDS;
        }

        // The Blender player started the WAV at the first release and cut it
        // at the start of frame 53 (52 intervals of 20 ms).
        float soundStart(int cue) {
            return (leadFrames + (cue == 0 ? 0 : BRIDGE_RELEASE_START)) * FRAME_SECONDS;
        }

        float soundEnd(int cue) {
            return cue == 0 ? soundStart(0) + CARDS * FRAME_SECONDS
                    : (leadFrames + BRIDGE_LAST_LANDING) * FRAME_SECONDS;
        }

        float releaseTime(float elapsed) {
            return Math.max(0f, elapsed - leadFrames * FRAME_SECONDS);
        }

        boolean hasBridge() {
            return this == BRIDGE || this == OPEN_BRIDGE || this == MID_BRIDGE;
        }

        /** Whether two sampled times produce the same mesh at a fixed aspect, view and gather. */
        boolean samePose(float previous, float elapsed) {
            if (previous == elapsed) return true;
            float previousLead = previous / FRAME_SECONDS;
            float lead = elapsed / FRAME_SECONDS;
            if (lead < leadFrames) {
                return previousLead < leadFrames
                        && stationaryOpeningFrame(previousLead) == stationaryOpeningFrame(lead);
            }
            return previousLead >= leadFrames
                    && stationaryReleaseFrame(releaseFrame(previous)) == stationaryReleaseFrame(releaseFrame(elapsed));
        }

        private static float stationaryOpeningFrame(float frame) {
            if (frame <= OPENING_SPLIT_START) return OPENING_SPLIT_START;
            if (frame >= OPENING_SPLIT_END && frame <= OPENING_CURL_START) return OPENING_SPLIT_END;
            return frame;
        }

        private float stationaryReleaseFrame(float frame) {
            if (!hasBridge()) {
                if (frame >= RIFFLE_LANDED && frame <= PUSH_START) return RIFFLE_LANDED;
            } else {
                if (frame >= BRIDGE_CROWN_FRAME && frame <= BRIDGE_RELEASE_START) return BRIDGE_CROWN_FRAME;
                if (this == MID_BRIDGE && frame >= BRIDGE_LAST_LANDING && frame <= bridgePushStart()) {
                    return BRIDGE_LAST_LANDING;
                }
            }
            return frame;
        }

        private float bridgePushStart() {
            return this == MID_BRIDGE ? BRIDGE_LAST_LANDING + MID_BRIDGE_PAUSE_FRAMES : BRIDGE_LAST_LANDING;
        }

        private float releaseFrame(float elapsed) {
            return MathUtils.clamp(releaseTime(elapsed) / FRAME_SECONDS, 0f, releaseFrames - 1f);
        }
    }

    private static final int PUSH_START = 65;
    private static final int PUSH_END = FRAME_COUNT - 1;
    static final float STANDARD_ASPECT = 63f / 88f;
    private static final float OPENING_TRAVEL = .52f;
    // The opening and layer stagger bound every card's outer edge across the full shuffle.
    static final float MAX_HALF_SPAN = .5f + OPENING_TRAVEL + spread(CARDS_PER_PACKET - 1) - spread(0);
    private static final float HELD_BEND = 1.39f;
    private static final int ROUND_STRIPS = 12;
    static final int STRIPS = 54;
    static final int VERTICES_PER_STRIP = 8;
    static final int VERTICES_PER_CARD = (STRIPS + 1) * VERTICES_PER_STRIP;
    static final int INDICES_PER_CARD = (STRIPS * 4 + 2) * 6;
    static final int FLOATS_PER_VERTEX = 7;

    final float[] vertices = new float[CARDS * VERTICES_PER_CARD * FLOATS_PER_VERTEX];
    private final float[] alongCard = new float[STRIPS + 1];
    private static final float[] halfWidths = new float[STRIPS + 1];
    private float cornerLength = Float.NaN;
    private int writeOffset;
    private float widthScale = 1f;
    private float thickness;
    private float gather;

    static {
        for (int s = 0; s <= STRIPS; s++) {
            int end = Math.min(s, STRIPS - s);
            float arc = end * MathUtils.HALF_PI / ROUND_STRIPS;
            float inset = end < ROUND_STRIPS ? GdxPlasticCard.CORNER_FRACTION * (1f - MathUtils.sin(arc)) : 0f;
            halfWidths[s] = STANDARD_ASPECT * (.5f - inset);
        }
    }

    private static float stripPosition(int strip, float radius) {
        int end = Math.min(strip, STRIPS - strip);
        float u = end < ROUND_STRIPS ? radius * (1f - MathUtils.cos(end * MathUtils.HALF_PI / ROUND_STRIPS))
                : MathUtils.lerp(radius, .5f, (end - ROUND_STRIPS) / (STRIPS * .5f - ROUND_STRIPS));
        return strip <= STRIPS / 2 ? u : 1f - u;
    }

    private static float perspectiveCornerLength(float aspect) {
        return Math.min(.5f, GdxPlasticCard.CORNER_FRACTION * aspect);
    }

    static float stackHeight(float aspect) {
        return CARDS * GdxPlasticCard.thickness(aspect);
    }

    /** Screen bounds of the two outer rims of the squared deck in a given table projection. */
    static void projectRestBounds(Matrix4 projection, float width, float height, float aspect,
            Rectangle bounds, Vector3 point) {
        float widthScale = aspect / STANDARD_ASPECT;
        float stackHeight = stackHeight(aspect);
        float left = Float.POSITIVE_INFINITY, bottom = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY, top = Float.NEGATIVE_INFINITY;
        float radius = perspectiveCornerLength(aspect);
        for (int s = 0; s <= STRIPS; s++) {
            float x = .5f - stripPosition(s, radius);
            for (int side = -1; side <= 1; side += 2) {
                for (int rim = 0; rim < 2; rim++) {
                    point.set(x, rim * stackHeight, side * halfWidths[s] * widthScale).prj(projection);
                    left = Math.min(left, point.x);
                    right = Math.max(right, point.x);
                    bottom = Math.min(bottom, point.y);
                    top = Math.max(top, point.y);
                }
            }
        }
        bounds.set((left + 1f) * width * .5f, (bottom + 1f) * height * .5f,
                (right - left) * width * .5f, (top - bottom) * height * .5f);
    }

    static short[] indices() {
        short[] indices = new short[CARDS * INDICES_PER_CARD];
        int next = 0;
        for (int card = 0; card < CARDS; card++) {
            int first = card * VERTICES_PER_CARD;
            for (int strip = 0; strip < STRIPS; strip++) {
                int a = first + strip * VERTICES_PER_STRIP;
                int b = a + VERTICES_PER_STRIP;
                next = quad(indices, next, a, b, b + 1, a + 1);
                next = quad(indices, next, a + 3, b + 3, b + 2, a + 2);
                next = quad(indices, next, a + 5, b + 5, b + 4, a + 4);
                next = quad(indices, next, a + 6, b + 6, b + 7, a + 7);
            }
            int last = first + STRIPS * VERTICES_PER_STRIP;
            next = quad(indices, next, first + 4, first + 6, first + 7, first + 5);
            next = quad(indices, next, last + 5, last + 7, last + 6, last + 4);
        }
        return indices;
    }

    void update(float elapsed) {
        update(elapsed, Motion.ORIGINAL);
    }

    void update(float elapsed, Motion motion) {
        update(elapsed, motion, STANDARD_ASPECT);
    }

    void update(float elapsed, Motion motion, float aspect) {
        update(elapsed, motion, aspect, false);
    }

    void update(float elapsed, Motion motion, float aspect, boolean perspective) {
        update(elapsed, motion, aspect, perspective, 0f);
    }

    void update(float elapsed, Motion motion, float aspect, boolean perspective, float gather) {
        this.gather = gather;
        float radius = perspective ? perspectiveCornerLength(aspect) : GdxPlasticCard.CORNER_FRACTION;
        if (radius != cornerLength) {
            for (int s = 0; s <= STRIPS; s++) alongCard[s] = stripPosition(s, radius);
            cornerLength = radius;
        }
        // Community cards set the width on the felt. Express the gauge in the
        // same long-edge units as the mesh so a different aspect cannot thicken the stack.
        thickness = GdxPlasticCard.thickness(aspect);
        widthScale = aspect / STANDARD_ASPECT;
        float leadFrame = elapsed / FRAME_SECONDS;
        if (leadFrame < motion.leadFrames) {
            writeOpening(leadFrame);
            return;
        }
        float frame = motion.releaseFrame(elapsed);
        if (motion.hasBridge() && frame > RIFFLE_LANDED) {
            writeBridge(frame, motion);
            return;
        }
        float push = smooth((frame - PUSH_START) / (PUSH_END - PUSH_START));
        writeOffset = 0;
        for (int order = 0; order < CARDS; order++) writeCard(frame, push, order);
    }

    private void writeOpening(float frame) {
        // Cut two contiguous packets. Once their ends clear, curl them into
        // the original riffle grip. The bottom of the lower packet and the
        // top heel of the upper packet stay at their squared stack heights.
        float split = smooth((frame - OPENING_SPLIT_START) / (OPENING_SPLIT_END - OPENING_SPLIT_START));
        float curl = smooth((frame - OPENING_CURL_START) / 21f);
        float approach = smooth((frame - 33f) / 13f);
        writeOffset = 0;
        for (int order = 0; order < CARDS; order++) {
            boolean upper = (order & 1) != 0;
            int layer = order / 2;
            float packed = (layer + .5f + (upper ? CARDS_PER_PACKET : 0)) * thickness;
            float base = MathUtils.lerp(packed, riffleHeight(order), curl);
            float outer = MathUtils.lerp(.5f + OPENING_TRAVEL * split, .5f + spread(0), approach)
                    + (spread(layer) - spread(0)) * curl;
            writeBentCard(order, base, outer, HELD_BEND * curl);
        }
    }

    private float riffleHeight(int order) {
        return (order + .5f) * thickness;
    }

    private void writeBridge(float frame, Motion motion) {
        boolean open = motion != Motion.BRIDGE;
        float gather = smooth((frame - RIFFLE_LANDED) / (69f - RIFFLE_LANDED));
        float archStart = open ? RIFFLE_LANDED : 69f;
        float bow = smooth((frame - archStart) / (BRIDGE_CROWN_FRAME - archStart));
        float fullCurvature = open ? OPEN_BRIDGE_CURVATURE : 1.85f;
        if (motion == Motion.MID_BRIDGE) {
            fullCurvature = MID_BRIDGE_CURVATURE;
        }
        float pushTime = MathUtils.clamp((frame - motion.bridgePushStart()) / BRIDGE_PUSH_FRAMES, 0f, 1f);
        float square = motion == Motion.MID_BRIDGE ? smooth(pushTime) : pushTime * (2f - pushTime);
        writeOffset = 0;
        for (int order = 0; order < CARDS; order++) {
            // The underside lands first. Adjacent cards have overlapping
            // release windows, leaving a moving fan underneath the crown.
            float release = BRIDGE_RELEASE_START + order * BRIDGE_CARD_INTERVAL;
            float remaining = smooth((release + BRIDGE_CARD_FALL - frame) / BRIDGE_CARD_FALL);
            float curvature = fullCurvature * bow * remaining;
            float initialOffset = spread(order / 2);
            float offset, support;
            if (open) {
                // Bend in place. Arc length to the foot on the felt is
                // asin(k * chord) / k. Both open bridges land on the same chord.
                support = OPEN_BRIDGE_SUPPORT;
                if (remaining < 1f) {
                    float chord = motion == Motion.MID_BRIDGE
                            ? MathUtils.lerp(OPEN_BRIDGE_HALF_CHORD, MID_BRIDGE_HALF_CHORD, remaining)
                            : OPEN_BRIDGE_HALF_CHORD;
                    support = curvature == 0f ? chord
                            : (float) Math.asin(curvature * chord) / curvature;
                }
                offset = support - .5f + (initialOffset - spread(0)) * remaining;
            } else {
                offset = MathUtils.lerp(initialOffset, .13f, gather);
                support = .5f + offset;
            }
            offset *= 1f - square;
            float base = riffleHeight(order);
            if (curvature == 0f) writeBentCard(order, base, .5f + offset, 0f);
            else writeArchedCard(order, base, offset, support, curvature);
        }
    }

    private void writeArchedCard(int order, float base, float spread, float support, float curvature) {
        float direction = (order & 1) != 0 ? -1f : 1f;
        // Concentric sheets with their own radii slide over each other while
        // bending. Using arc length as the coordinate preserves the length of every sheet.
        curvature *= 1f - gather;
        if (curvature < .0001f) {
            writeBentCard(order, base, .5f + spread, 0f);
            return;
        }
        spread *= 1f - gather;
        float radius = 1f / curvature + base;
        float halfAngle = support * curvature * .5f;
        float rise = 2f / curvature * (float) Math.pow(Math.sin(halfAngle), 2);
        for (int s = 0; s <= STRIPS; s++) {
            float angle = direction * (.5f + spread - alongCard[s]) / radius;
            float sin = (float) Math.sin(angle), cos = (float) Math.cos(angle);
            float halfSin = (float) Math.sin(angle * .5f);
            float x = radius * sin;
            float y = base + rise - 2f * radius * halfSin * halfSin;
            writeStrip(order, s, x, y, direction, direction * sin, cos);
        }
    }

    private static float spread(int layer) {
        return MathUtils.lerp(.325f, .405f, layer / (CARDS_PER_PACKET - 1f));
    }

    private void writeCard(float frame, float push, int order) {
        int layer = order / 2;
        float fall = smooth((frame - order) / FALL_FRAMES);
        float bend = HELD_BEND * (1f - fall);
        // Each outer end stays in its own interleaved slot throughout the release.
        float base = riffleHeight(order);
        float outer = .5f + spread(layer) * (1f - push);
        writeBentCard(order, base, outer, bend);
    }

    private void writeBentCard(int order, float base, float outer, float bend) {
        if (gather > 0f) {
            base = MathUtils.lerp(base, riffleHeight(order), gather);
            outer = MathUtils.lerp(outer, .5f, gather);
            bend *= 1f - gather;
        }
        boolean left = (order & 1) != 0;
        float direction = left ? -1f : 1f;
        for (int s = 0; s <= STRIPS; s++) {
            float u = alongCard[s];
            float angle = u * bend;
            float sin = (float) Math.sin(angle);
            float cos = (float) Math.cos(angle);
            // Integrate a unit tangent along the neutral surface. The two skins
            // are always one material thickness apart along its local normal.
            float travel = bend > .0001f ? sin / bend : u;
            // Half-angle identity avoids cancellation near the end of a fall.
            float lift = travel * sin / (1f + cos);
            float x = direction * (outer - travel);
            float y = base + lift;
            writeStrip(order, s, x, y, direction, sin, cos);
        }
    }

    private void writeStrip(int order, int s, float x, float y, float direction, float sin, float cos) {
        int face = faceIndex(order);
        boolean left = direction < 0f;
        float u = alongCard[s];
        float half = thickness * .5f;
        float nx = direction * sin * half;
        float ny = cos * half;
        float z = direction * halfWidths[s] * widthScale;
        float inset = .5f - halfWidths[s] / STANDARD_ASPECT;
        float shade = .84f + (left ? -.13f : .22f) * sin;
        float faceShade = .54f + .49f * sin;
        vertex(x + nx, y + ny, -z, inset, u, -1, shade);
        vertex(x + nx, y + ny, z, 1f - inset, u, -1, shade);
        vertex(x - nx, y - ny, -z, inset, 1f - u, face, faceShade);
        vertex(x - nx, y - ny, z, 1f - inset, 1f - u, face, faceShade);
        float edgeLight = .965f + .025f * (float) Math.cos((x + .42f) * 13f);
        vertex(x + nx, y + ny, -z, 0, 0, -2, edgeLight);
        vertex(x - nx, y - ny, -z, 0, 0, -2, edgeLight - .035f);
        vertex(x + nx, y + ny, z, 0, 0, -2, edgeLight);
        vertex(x - nx, y - ny, z, 0, 0, -2, edgeLight - .035f);
    }

    static int faceIndex(int order) {
        int layer = order / 2;
        boolean left = (order & 1) != 0;
        // The last lifted face in the Blender sequence is the ace of hearts.
        boolean firstHalf = layer == CARDS_PER_PACKET - 1 ? !left : left;
        return firstHalf ? layer : CARDS_PER_PACKET + layer;
    }

    private void vertex(float x, float y, float z, float u, float v, float material, float shade) {
        vertices[writeOffset++] = x;
        vertices[writeOffset++] = y;
        vertices[writeOffset++] = z;
        vertices[writeOffset++] = u;
        vertices[writeOffset++] = v;
        vertices[writeOffset++] = material;
        vertices[writeOffset++] = shade;
    }

    private static int quad(short[] indices, int next, int a, int b, int c, int d) {
        indices[next++] = (short) a;
        indices[next++] = (short) b;
        indices[next++] = (short) c;
        indices[next++] = (short) a;
        indices[next++] = (short) c;
        indices[next++] = (short) d;
        return next;
    }

    private static float smooth(float progress) {
        float t = MathUtils.clamp(progress, 0f, 1f);
        return t * t * (3f - 2f * t);
    }
}
