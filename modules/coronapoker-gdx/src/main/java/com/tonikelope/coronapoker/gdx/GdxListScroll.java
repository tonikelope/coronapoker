/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Rectangle;

/** Scroll position of a native list whose rows all have the same height. */
final class GdxListScroll {

    private final Rectangle track = new Rectangle();
    private int first;
    private int maximum;
    private float thumbHeight;

    void reset() {
        first = 0;
        maximum = 0;
        track.set(0f, 0f, 0f, 0f);
    }

    int first(int count, int visible) {
        first = MathUtils.clamp(first, 0, maximum(count, visible));
        return first;
    }

    void wheel(float amount, int count, int visible) {
        if (amount == 0f) return;
        int direction = amount > 0f ? 1 : -1;
        first += direction * Math.max(1, Math.round(Math.abs(amount)));
        first(count, visible);
    }

    boolean contains(float x, float y) {
        return maximum > 0 && GdxSettingsLayout.verticalScrollbarContains(track, x, y);
    }

    Rectangle track() {
        return track;
    }

    int maximum() {
        return maximum;
    }

    int first() {
        return first;
    }

    float thumbHeight() {
        return thumbHeight;
    }

    void setRatio(float ratio) {
        first = Math.round(MathUtils.clamp(ratio, 0f, 1f) * maximum);
    }

    void draw(ShapeRenderer shapes, float x, float y, float height,
            int count, int visible, float alpha) {
        maximum = maximum(count, visible);
        if (maximum == 0) return;
        track.set(x, y, GdxSettingsLayout.SCROLLBAR_WIDTH, height);
        thumbHeight = thumbHeight(height, count, visible);
        float ratio = first(count, visible) / (float) maximum;
        GdxSettingsStyle.drawRowScrollbar(shapes, x, y, height,
                y + (height - thumbHeight) * (1f - ratio), thumbHeight, alpha);
    }

    private static int maximum(int count, int visible) {
        return Math.max(0, count - visible);
    }

    private static float thumbHeight(float height, int count, int visible) {
        return Math.min(height, Math.max(24f, height * visible / count));
    }
}
