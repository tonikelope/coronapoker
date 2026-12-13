/* Copyright (C) 2026 tonikelope. GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.utils.FloatArray;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GdxStandingChipMeshTest {
    @Test void splitPileHasOneContactShadowAndKeepsTheOriginalTriangleOrder() throws Exception {
        var expanded = GdxPerspectiveTable.class.getDeclaredMethod("appendChip", FloatArray.class,
                float.class, float.class, float.class, float.class, float.class, float.class,
                boolean.class, boolean.class);
        expanded.setAccessible(true);
        var indexed = new GdxStandingChipMesh();
        int limit = GdxStandingChipMesh.MAX_INDEXED_CHIPS;
        var vertices = new FloatArray();
        var reference = new FloatArray();
        int corners = 0;
        for (int start = 0; start < 2 * limit + 1; start += limit) {
            boolean base = start == 0;
            int count = Math.min(limit, 2 * limit + 1 - start);
            short[] indices = GdxStandingChipMesh.indices(count, base);
            vertices.clear();
            for (int local = 0; local < count; local++) {
                int level = start + local;
                float x = 25.25f + level * .012f, z = -132.5f, bottom = level * 2.7f;
                float rotation = (level % 8) * .79f;
                indexed.append(vertices, x, z, 27.1f, bottom, 2.7f, rotation, level == 0);
                reference.clear();
                expanded.invoke(null, reference, x, z, 27.1f, bottom, 2.7f, rotation, level == 0, false);
                int from = GdxStandingChipMesh.firstIndex(local, base);
                int to = GdxStandingChipMesh.firstIndex(local + 1, base);
                assertEquals(reference.size, (to - from) * 9);
                for (int i = from; i < to; i++) {
                    int vertex = Short.toUnsignedInt(indices[i]) * 9;
                    for (int k = 0; k < 9; k++) {
                        if (vertices.get(vertex + k) != reference.get((i - from) * 9 + k)) {
                            fail("Triangle data changed at level " + level + ", corner " + i + ", component " + k);
                        }
                    }
                }
            }
            assertTrue(vertices.size / 9 <= (1 << 16));
            corners += indices.length;
        }
        assertEquals((2 * limit + 1) * 48 * 21 + 48 * 3, corners);
    }
}
