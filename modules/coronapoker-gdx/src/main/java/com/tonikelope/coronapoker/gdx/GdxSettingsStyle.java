/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Rectangle;

/**
 * Canonical visual tokens for every GDX settings surface.
 *
 * <p>The menu and waiting room share {@link GdxFrontendScreen}, while the live
 * table has its own renderer.  Keeping the complete palette, typography and
 * control geometry here prevents the table from becoming a merely similar
 * second theme.</p>
 */
final class GdxSettingsStyle {

    static final int TITLE_FONT_SIZE = 58;
    static final int HEADING_FONT_SIZE = 30;
    /** Dedicated glyph size for the compact minus/plus settings buttons. */
    static final int STEPPER_SIGN_FONT_SIZE = 38;
    static final int ACTION_FONT_SIZE = 26;
    static final int BODY_FONT_SIZE = 24;
    static final int NUMERIC_FONT_SIZE = 22;
    static final int CONTROL_LABEL_FONT_SIZE = 20;
    static final int SMALL_FONT_SIZE = 18;
    static final int TINY_FONT_SIZE = 15;

    /** One glass layer shared by menu, lobby and live-table settings. */
    static final int PANEL_RGBA = 0x101a2ecc;
    /** The content well is an outline only; it must not compound panel alpha. */
    static final int CONTENT_RGBA = 0x101a2e00;
    static final int PANEL_LIGHT_RGBA = 0x111a2add;
    static final int CYAN_RGBA = 0x36d9ffff;
    static final int CYAN_DARK_RGBA = 0x176b83ff;
    /** Accent reserved for values whose active media comes from a MOD. */
    static final int MOD_OVERRIDE_RGBA = 0x36d9ffff;
    /** Read-only/disabled variant of {@link #MOD_OVERRIDE_RGBA}. */
    static final int MOD_OVERRIDE_DISABLED_RGBA = 0x176b83ff;
    static final int GOLD_RGBA = 0xffe07aff;
    static final int LINE_RGBA = 0x31445fff;
    static final int MUTED_RGBA = 0xdbe5f3ff;
    static final int DISABLED_RGBA = 0x526078ff;
    static final int DISABLED_LINE_RGBA = 0x253044ff;
    static final int DISABLED_FILL_RGBA = 0x0b111ddd;
    /** A live-table rule that is visible but cannot change mid-game. */
    static final int LOCKED_RGBA = 0xff6874ff;
    static final int LOCKED_LINE_RGBA = 0xd94b58ff;
    static final int LOCKED_FILL_RGBA = 0x2a1018dd;
    /** A host-authoritative row shown read-only to a connected client. */
    static final int SERVER_ONLY_RGBA = 0xffdf72ff;
    static final int SERVER_ONLY_LINE_RGBA = 0xd5a838ff;
    static final int SERVER_ONLY_FILL_RGBA = 0x2a2410dd;
    static final int PRESSED_FILL_RGBA = 0x0b1424ff;
    static final int TOGGLE_OFF_RGBA = 0x253248ff;
    static final int TOGGLE_ON_RGBA = 0x20c765ff;
    static final int TOGGLE_KNOB_OFF_RGBA = 0x8290a4ff;
    static final int TOGGLE_KNOB_ON_RGBA = 0xb8ffc5ff;

    private static final Color ROW_DISABLED_BORDER = new Color(
            DISABLED_LINE_RGBA);
    private static final Color ROW_HOVER_BORDER = new Color(CYAN_RGBA);
    private static final Color SLIDER_DISABLED_THUMB = new Color(0x34829bff);
    private static final Color ROW_BORDER = new Color(LINE_RGBA);
    private static final Color ROW_DISABLED_FILL = new Color(
            DISABLED_FILL_RGBA);
    private static final Color ROW_LOCKED_BORDER = new Color(
            LOCKED_LINE_RGBA);
    private static final Color ROW_LOCKED_FILL = new Color(LOCKED_FILL_RGBA);
    private static final Color LOCKED_TEXT = new Color(LOCKED_RGBA);
    private static final Color ROW_SERVER_ONLY_BORDER = new Color(
            SERVER_ONLY_LINE_RGBA);
    private static final Color ROW_SERVER_ONLY_FILL = new Color(
            SERVER_ONLY_FILL_RGBA);
    private static final Color SERVER_ONLY_TEXT = new Color(SERVER_ONLY_RGBA);
    private static final Color ROW_PRESSED_FILL = new Color(
            PRESSED_FILL_RGBA);
    private static final Color ROW_FILL = new Color(PANEL_LIGHT_RGBA);
    private static final Color GOLD = new Color(GOLD_RGBA);
    private static final Color CYAN = new Color(CYAN_RGBA);
    private static final Color CYAN_DARK = new Color(CYAN_DARK_RGBA);
    private static final Color SHORTCUT_DESCRIPTION = new Color(0xffffffff);
    private static final Color SHORTCUT_KEY_FILL = new Color(0x07111fff);
    private static final Color ROW_SCROLL_TRACK = new Color(0x1f334feb);
    private static final Color ROW_SCROLL_THUMB = new Color(CYAN_RGBA);
    private static final Color TOGGLE_OFF = new Color(TOGGLE_OFF_RGBA);
    private static final Color TOGGLE_ON = new Color(TOGGLE_ON_RGBA);
    private static final Color TOGGLE_KNOB_OFF = new Color(
            TOGGLE_KNOB_OFF_RGBA);
    private static final Color TOGGLE_KNOB_ON = new Color(
            TOGGLE_KNOB_ON_RGBA);
    private static final Color TOGGLE_TRACK_SCRATCH = new Color();
    private static final Color TOGGLE_KNOB_SCRATCH = new Color();

    static final float TOGGLE_WIDTH = 66f;
    static final float TOGGLE_HEIGHT = 38f;
    static final float TOGGLE_RIGHT_INSET = 22f;
    static final float TOGGLE_BOTTOM_INSET = 15f;
    static final float TOGGLE_KNOB_RADIUS = 14f;
    static final float TOGGLE_KNOB_START = 19f;
    static final float TOGGLE_KNOB_TRAVEL = 28f;

    private GdxSettingsStyle() {
    }

    static Color rowBorder(boolean enabled, boolean hovered) {
        return !enabled ? ROW_DISABLED_BORDER
                : hovered ? ROW_HOVER_BORDER : ROW_BORDER;
    }

    static Color rowFill(boolean enabled, boolean pressed) {
        return !enabled ? ROW_DISABLED_FILL
                : pressed ? ROW_PRESSED_FILL : ROW_FILL;
    }

    /**
     * Shortcut text is a semantic settings token, not a renderer-local
     * choice.  Menu, waiting room and live table must therefore consume the
     * exact same Color instance for both normal and capture states.
     */
    static Color shortcutKeyText(boolean capturing) {
        return capturing ? GOLD : CYAN;
    }

    static Color shortcutDescriptionText() {
        return SHORTCUT_DESCRIPTION;
    }

    static Color lockedText() {
        return LOCKED_TEXT;
    }

    static Color serverOnlyText() {
        return SERVER_ONLY_TEXT;
    }

    static Color toggleTrack(float animation) {
        return TOGGLE_TRACK_SCRATCH.set(TOGGLE_OFF).lerp(
                TOGGLE_ON, animation);
    }

    static Color toggleKnob(float animation) {
        return TOGGLE_KNOB_SCRATCH.set(TOGGLE_KNOB_OFF).lerp(
                TOGGLE_KNOB_ON, animation);
    }

    static void drawRow(ShapeRenderer shapes, float x, float y, float width,
            float height, boolean enabled, boolean hovered, boolean pressed,
            float alpha) {
        Color fill = rowFill(enabled, pressed);
        Color border = rowBorder(enabled, hovered);
        drawRow(shapes, x, y, width, height, border, fill, alpha);
    }

    static void drawLockedRow(ShapeRenderer shapes, float x, float y,
            float width, float height, float alpha) {
        drawRow(shapes, x, y, width, height, ROW_LOCKED_BORDER,
                ROW_LOCKED_FILL, alpha);
    }

    static void drawServerOnlyRow(ShapeRenderer shapes, float x, float y,
            float width, float height, float alpha) {
        drawRow(shapes, x, y, width, height, ROW_SERVER_ONLY_BORDER,
                ROW_SERVER_ONLY_FILL, alpha);
    }

    static void drawShortcutRow(ShapeRenderer shapes,
            GdxSettingsLayout.ShortcutRow row, boolean capturing,
            float alpha) {
        drawRow(shapes, row.bounds().x, row.bounds().y,
                row.bounds().width, row.bounds().height,
                capturing ? GOLD : ROW_BORDER, ROW_FILL, alpha);
        drawRow(shapes, row.key().x, row.key().y,
                row.key().width, row.key().height,
                capturing ? GOLD : CYAN_DARK, SHORTCUT_KEY_FILL, alpha);
    }

    static void drawDebugConsole(ShapeRenderer shapes, Rectangle bounds,
            float alpha) {
        GdxUiDialogStyle.drawInset(shapes, bounds.x, bounds.y,
                bounds.width, bounds.height, alpha);
    }

    static void drawDebugScrollbar(ShapeRenderer shapes, float x, float y,
            float height, float thumbY, float thumbHeight, float alpha) {
        shapes.setColor(ROW_BORDER.r, ROW_BORDER.g, ROW_BORDER.b,
                0.85f * alpha);
        roundedRect(shapes, x, y, GdxSettingsLayout.SCROLLBAR_WIDTH,
                height, GdxSettingsLayout.SCROLLBAR_WIDTH / 2f);
        shapes.setColor(CYAN.r, CYAN.g, CYAN.b, 0.88f * alpha);
        roundedRect(shapes, x, thumbY,
                GdxSettingsLayout.SCROLLBAR_WIDTH, thumbHeight,
                GdxSettingsLayout.SCROLLBAR_WIDTH / 2f);
    }

    static void drawRowScrollbar(ShapeRenderer shapes, float x, float y,
            float height, float thumbY, float thumbHeight, float alpha) {
        shapes.setColor(ROW_SCROLL_TRACK.r, ROW_SCROLL_TRACK.g,
                ROW_SCROLL_TRACK.b, ROW_SCROLL_TRACK.a * alpha);
        roundedRect(shapes, x, y, GdxSettingsLayout.SCROLLBAR_WIDTH,
                height, GdxSettingsLayout.SCROLLBAR_WIDTH / 2f);
        shapes.setColor(ROW_SCROLL_THUMB.r, ROW_SCROLL_THUMB.g,
                ROW_SCROLL_THUMB.b, 0.96f * alpha);
        roundedRect(shapes, x, thumbY,
                GdxSettingsLayout.SCROLLBAR_WIDTH, thumbHeight,
                GdxSettingsLayout.SCROLLBAR_WIDTH / 2f);
    }

    /** Same border language as the settings content well, with no bevel. */
    static void drawGroupFrame(ShapeRenderer shapes, Rectangle bounds,
            float alpha) {
        Color line = ROW_BORDER;
        shapes.setColor(0.025f, 0.055f, 0.10f, 0.30f * alpha);
        roundedRect(shapes, bounds.x, bounds.y, bounds.width, bounds.height,
                16f);
        shapes.setColor(line.r, line.g, line.b, line.a * alpha);
        roundedRectOutline(shapes, bounds.x + 1f, bounds.y + 1f,
                bounds.width - 2f, bounds.height - 2f, 15f, 2f);
    }

    static void drawAngleSlider(ShapeRenderer shapes, Rectangle row, Rectangle track, float progress,
            boolean enabled, float alpha) {
        drawRow(shapes, row.x, row.y, row.width, row.height, ROW_BORDER, ROW_FILL, enabled ? alpha : alpha * .42f);
        drawSliderTrack(shapes, track, progress, enabled, alpha);
    }

    static void drawSliderTrack(ShapeRenderer shapes, Rectangle track, float progress, boolean enabled, float alpha) {
        if (track.width <= 0f || track.height <= 0f || alpha <= 0f) return;
        float thumbRadius = 9f;
        float thumbX = track.x + track.width * progress;
        float centerY = track.y + track.height * .5f;
        drawSliderRail(shapes, track, thumbX, thumbRadius, enabled ? alpha : alpha * .42f);
        Color thumb = enabled ? ROW_HOVER_BORDER : SLIDER_DISABLED_THUMB;
        shapes.setColor(thumb.r, thumb.g, thumb.b, alpha);
        shapes.circle(thumbX, centerY, thumbRadius, 24);
    }

    private static void drawSliderRail(ShapeRenderer shapes, Rectangle track,
            float thumbX, float thumbRadius, float alpha) {
        float halfHeight = track.height * .5f;
        float end = track.x + track.width;
        float corner = Math.min(4f, Math.min(halfHeight, track.width * .5f));
        int strips = 12;
        // End the rail at the edge of the disc so it cannot show through it during a fade.
        for (int i = 0; i < strips; i++) {
            float lower = track.height * i / strips;
            float upper = track.height * (i + 1) / strips;
            float lowerChord = sliderChord(thumbRadius, lower - halfHeight);
            float upperChord = sliderChord(thumbRadius, upper - halfHeight);
            float lowerEnd = end - corner + sliderChord(corner, Math.abs(lower - halfHeight) - (halfHeight - corner));
            float upperEnd = end - corner + sliderChord(corner, Math.abs(upper - halfHeight) - (halfHeight - corner));
            float y = track.y + lower;
            float top = track.y + upper;

            shapes.setColor(ROW_HOVER_BORDER.r, ROW_HOVER_BORDER.g, ROW_HOVER_BORDER.b, alpha);
            drawSliderStrip(shapes, track.x, Math.max(track.x, thumbX - lowerChord),
                    track.x, Math.max(track.x, thumbX - upperChord), y, top);
            shapes.setColor(ROW_BORDER.r, ROW_BORDER.g, ROW_BORDER.b, alpha);
            drawSliderStrip(shapes, Math.min(lowerEnd, thumbX + lowerChord), lowerEnd,
                    Math.min(upperEnd, thumbX + upperChord), upperEnd, y, top);
        }
    }

    private static float sliderChord(float radius, float offset) {
        return (float) Math.sqrt(Math.max(0f, radius * radius - offset * offset));
    }

    private static void drawSliderStrip(ShapeRenderer shapes, float left, float right,
            float topLeft, float topRight, float y, float top) {
        shapes.triangle(left, y, right, y, topRight, top);
        shapes.triangle(left, y, topRight, top, topLeft, top);
    }

    private static void drawRow(ShapeRenderer shapes, float x, float y,
            float width, float height, Color border, Color fill,
            float alpha) {
        shapes.setColor(fill.r, fill.g, fill.b, fill.a * alpha);
        roundedRect(shapes, x, y, width, height,
                Math.min(14f, height / 2f));
        GdxGlassBevel.draw(shapes, x, y, width, height,
                Math.min(14f, height / 2f),
                0.13f, alpha);
        shapes.setColor(border.r, border.g, border.b, border.a * alpha);
        roundedRectOutline(shapes, x + 1f, y + 1f,
                width - 2f, height - 2f,
                Math.min(13f, height / 2f - 1f), 2f);
    }

    static void drawUnavailableAudioRow(ShapeRenderer shapes, Rectangle row,
            float alpha) {
        drawLockedRow(shapes, row.x, row.y, row.width, row.height, alpha);
        drawToggle(shapes, row.x, row.y, row.width, 0f, alpha);
    }

    static void drawToggle(ShapeRenderer shapes, float x, float y,
            float width, float animation, float alpha) {
        drawSwitch(shapes, x + width - TOGGLE_WIDTH - TOGGLE_RIGHT_INSET,
                y + TOGGLE_BOTTOM_INSET, 1f, animation, alpha);
    }

    static void drawSwitch(ShapeRenderer shapes, float trackX, float trackY,
            float scale, float animation, float alpha) {
        float height = TOGGLE_HEIGHT * scale;
        Color track = toggleTrack(animation);
        shapes.setColor(track.r, track.g, track.b, alpha);
        roundedRect(shapes, trackX, trackY, TOGGLE_WIDTH * scale, height, height / 2f);
        Color knob = toggleKnob(animation);
        shapes.setColor(knob.r, knob.g, knob.b, alpha);
        GdxAntialiasedRoundedRect.fillCircle(shapes,
                trackX + (TOGGLE_KNOB_START + TOGGLE_KNOB_TRAVEL * animation) * scale,
                trackY + height / 2f, TOGGLE_KNOB_RADIUS * scale);
    }

    private static void roundedRect(ShapeRenderer shapes, float x, float y,
            float width, float height, float radius) {
        GdxAntialiasedRoundedRect.fill(shapes, x, y, width, height, radius);
    }

    private static void roundedRectOutline(ShapeRenderer shapes, float x,
            float y, float width, float height, float radius,
            float thickness) {
        GdxAntialiasedRoundedRect.outline(shapes, x, y, width, height,
                radius, thickness);
    }
}
