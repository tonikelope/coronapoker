/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.graphics.VertexAttribute;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.VertexAttributes.Usage;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.FloatArray;
import com.badlogic.gdx.utils.IntMap;

/** Indexed versions of the original 48-sided table-chip surfaces. */
final class GdxStandingChipMesh {
    private static final int SEGMENTS = 48;
    private static final int RING = SEGMENTS + 1;
    private static final int SHADOW_VERTICES = 1 + RING;
    private static final int CHIP_VERTICES = 1 + RING * 7;
    private static final int CHIP_INDICES = SEGMENTS * 21;
    private static final int SHADOW_INDICES = SEGMENTS * 3;
    static final int MAX_INDEXED_CHIPS = ((1 << 16) - SHADOW_VERTICES) / CHIP_VERTICES;
    private static final float[] ANGLES = new float[RING];

    static {
        for (int i = 0; i < RING; i++) ANGLES[i] = i * MathUtils.PI2 / SEGMENTS;
    }

    private static final int STRIDE = 9;

    private final IntMap<Template> templates = new IntMap<>();

    private static final class Template {
        final FloatArray vertices = new FloatArray((SHADOW_VERTICES + CHIP_VERTICES) * STRIDE);
        float diameter = Float.NaN;

        void resize(float diameter, float rotation) {
            this.diameter = diameter;
            vertices.clear();
            float radius = diameter * .5f;
            float extent = radius * 1.08f;
            GdxPerspectiveTable.potVertex(vertices, 0f, 0f, extent, 0f, 0f, 0f, rotation, true, 1f, -1f);
            ring(vertices, 0f, 0f, extent, 0f, 1f, rotation, true, 1f, -1f);
            GdxPerspectiveTable.potVertex(vertices, 0f, 0f, radius, 0f, 0f, 0f, rotation, true, 1f, 1f);
            ring(vertices, 0f, 0f, radius, 0f, .985f, rotation, true, 1f, 1f);
            ring(vertices, 0f, 0f, radius, 0f, .985f, rotation, false, -.6f, 1f);
            ring(vertices, 0f, 0f, radius, 0f, 1f, rotation, false, -.6f, 1f);
            ring(vertices, 0f, 0f, radius, 0f, 1f, rotation, false, 0f, 1f);
            ring(vertices, 0f, 0f, radius, 0f, 1f, rotation, false, 0f, 1f);
            ring(vertices, 0f, 0f, radius, 0f, 1f, rotation, false, .6f, 1f);
            ring(vertices, 0f, 0f, radius, 0f, .985f, rotation, false, .6f, 1f);
        }
    }

    private Template template(float diameter, float rotation) {
        int key = Float.floatToIntBits(rotation);
        Template template = templates.get(key);
        if (template == null) {
            template = new Template();
            templates.put(key, template);
        }
        if (template.diameter != diameter) template.resize(diameter, rotation);
        return template;
    }

    void prepare(float diameter, float rotation) {
        template(diameter, rotation);
    }

    void append(FloatArray into, float x, float z, float diameter, float bottom,
            float thickness, float rotation, boolean shadow) {
        Template template = template(diameter, rotation);
        int at = into.size;
        int offset = shadow ? 0 : SHADOW_VERTICES * STRIDE;
        into.addAll(template.vertices.items, offset, template.vertices.size - offset);

        // Positions retain the original order of floating-point operations.
        float base = bottom + .04f;
        float bevel = Math.min(thickness * .20f, diameter * .015f);
        float top = base + thickness;
        float upperBevel = base + (thickness - bevel);
        float lowerBevel = base + bevel;
        float[] positions = into.items;
        if (shadow) at = place(positions, at, SHADOW_VERTICES, x, bottom + .02f, z);
        at = place(positions, at, RING + 1, x, top, z);
        at = place(positions, at, RING, x, base, z);
        at = place(positions, at, RING * 2, x, lowerBevel, z);
        at = place(positions, at, RING * 2, x, upperBevel, z);
        place(positions, at, RING, x, top, z);
    }

    private static int place(float[] vertices, int start, int count, float x, float y, float z) {
        int end = start + count * STRIDE;
        for (int at = start; at < end; at += STRIDE) {
            vertices[at] = x + vertices[at];
            vertices[at + 1] = y;
            vertices[at + 2] = z + vertices[at + 2];
        }
        return end;
    }

    private static void ring(FloatArray into, float x, float z, float radius, float y,
            float radial, float rotation, boolean top, float normalY, float visibility) {
        for (float angle : ANGLES) {
            GdxPerspectiveTable.potVertex(into, x, z, radius, y, radial, angle, rotation, top, normalY, visibility);
        }
    }

    static int firstIndex(int level, boolean base) {
        return level * CHIP_INDICES + (base && level > 0 ? SHADOW_INDICES : 0);
    }

    static Mesh reserve(Mesh mesh, int chips, boolean base) {
        if (mesh == null || mesh.getMaxIndices() < firstIndex(chips, base)) {
            if (mesh != null) mesh.dispose();
            int capacity = Math.min(MAX_INDEXED_CHIPS, MathUtils.nextPowerOfTwo(chips));
            mesh = new Mesh(false, true, capacity * CHIP_VERTICES + (base ? SHADOW_VERTICES : 0),
                    firstIndex(capacity, base), new VertexAttributes(new VertexAttribute(Usage.Position, 3, "a_position"),
                            new VertexAttribute(Usage.TextureCoordinates, 2, "a_texCoord0"),
                            new VertexAttribute(Usage.Generic, 1, "a_light"),
                            new VertexAttribute(Usage.Normal, 3, "a_normal")));
            mesh.setIndices(indices(capacity, base));
        }
        return mesh;
    }

    static Mesh upload(Mesh mesh, FloatArray geometry, int chips, boolean base) {
        mesh = reserve(mesh, chips, base);
        mesh.setVertices(geometry.items, 0, geometry.size);
        return mesh;
    }

    static short[] indices(int chips, boolean base) {
        short[] result = new short[firstIndex(chips, base)];
        int at = 0;
        for (int chip = 0; chip < chips; chip++) {
            int center = (base ? SHADOW_VERTICES : 0) + chip * CHIP_VERTICES;
            for (int edge = 0; edge < SEGMENTS; edge++) {
                if (base && chip == 0) at = triangle(result, at, 0, edge + 1, edge + 2);
                at = triangle(result, at, center, center + edge + 1, center + edge + 2);
                for (int band = 0; band < 3; band++) {
                    int low = center + 1 + (band * 2 + 1) * RING + edge;
                    int high = low + RING;
                    at = triangle(result, at, low, high, high + 1);
                    at = triangle(result, at, low, high + 1, low + 1);
                }
            }
        }
        return result;
    }

    private static int triangle(short[] into, int offset, int a, int b, int c) {
        into[offset] = (short) a;
        into[offset + 1] = (short) b;
        into[offset + 2] = (short) c;
        return offset + 3;
    }
}
