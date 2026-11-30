package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Rectangle;

/** One renderer-native button material shared by every GDX screen. */
final class GdxUiButtonStyle {

    enum Tone { NEUTRAL, FEATURED, POSITIVE, DANGER }

    static void drawStepperSign(ShapeRenderer shapes, Rectangle button,
            boolean plus, Color color, float alpha) {
        drawStepperSign(shapes, button.x, button.y, button.width, button.height,
                plus, color, alpha);
    }

    static void drawStepperSign(ShapeRenderer shapes, float x, float y,
            float width, float height, boolean plus, Color color, float alpha) {
        float size = Math.min(width, height);
        float arm = Math.min(11f, size * .18f);
        float halfStroke = Math.min(1.75f, size * .035f);
        float cx = x + width / 2f, cy = y + height / 2f;
        shapes.setColor(color.r, color.g, color.b, color.a * alpha);
        shapes.rect(cx - arm, cy - halfStroke, arm * 2f, halfStroke * 2f);
        if (plus) {
            shapes.rect(cx - halfStroke, cy - arm, halfStroke * 2f, arm - halfStroke);
            shapes.rect(cx - halfStroke, cy + halfStroke, halfStroke * 2f, arm - halfStroke);
        }
    }

    private static final Color CYAN = new Color(0x36d9ffff);
    private static final Color CYAN_DARK = new Color(0x176b83ff);
    private static final Color GOLD = new Color(0xffe07aff);
    private static final Color LINE = new Color(0x31445fff);
    private static final Color POSITIVE = new Color(0x4caf50ff);
    private static final Color DANGER = new Color(0xf44336ff);
    private static final Color DISABLED = new Color(0x71809aff);
    private static final Color POSITIVE_HOVER = new Color(0x8af59aff);
    private static final Color DANGER_HOVER = new Color(0xff8080ff);
    private static final Color FEATURED_HOVER = new Color(0xfff2b0ff);
    private static final Color DISABLED_FILL = new Color(0x0b1220b8);
    private static final Color POSITIVE_FILL = new Color(0x195335e8);
    private static final Color POSITIVE_PRESSED_FILL = new Color(0x123a25f2);
    private static final Color DANGER_FILL = new Color(0x65202ae8);
    private static final Color DANGER_PRESSED_FILL = new Color(0x47141df2);
    private static final Color FEATURED_FILL = new Color(0x123047e8);
    private static final Color FEATURED_PRESSED_FILL = new Color(0x091827f2);
    private static final Color NEUTRAL_FILL = new Color(0x0b1729c7);
    private static final Color NEUTRAL_PRESSED_FILL = new Color(0x07111fd9);
    private static final Color CUSTOM_SURFACE = new Color();
    private static final Color RESOLVED_ACCENT = new Color();
    private static final Color RESOLVED_PALETTE_ACCENT = new Color();
    private static final float QR_ICON_MARGIN = 12f;
    private static final float QR_ICON_SIZE = 22f;
    private static final float QR_LABEL_GAP = 7f;

    private GdxUiButtonStyle() {
    }

    /**
     * Canonical breathing room for every textual button label.
     *
     * <p>Small controls retain useful text area while regular dialog buttons
     * always keep a clearly visible margin even with long translations.</p>
     */
    static float labelHorizontalInset(float width) {
        return Math.min(26f, Math.max(14f, width * 0.12f));
    }

    static float labelContentWidth(float width) {
        return Math.max(1f, width - 2f * labelHorizontalInset(width));
    }

    /**
     * Smallest acceptable breathing room before choosing a smaller native
     * button font.  This second boundary prevents the preferred safe area
     * from forcing fractional glyph scaling while still keeping text visibly
     * detached from the button edge.
     */
    static float minimumLabelHorizontalInset(float width) {
        return Math.min(14f, Math.max(12f, width * 0.08f));
    }

    static float nativeLabelContentWidth(float width) {
        return Math.max(1f,
                width - 2f * minimumLabelHorizontalInset(width));
    }

    static Rectangle qrLabelBounds(Rectangle button) {
        float inset = QR_ICON_MARGIN + QR_ICON_SIZE + QR_LABEL_GAP;
        return new Rectangle(button.x + inset, button.y,
                button.width - 2f * inset, button.height);
    }

    static Rectangle centeredQrLabelBounds(Rectangle button, float labelWidth) {
        float contentWidth = QR_ICON_SIZE + QR_LABEL_GAP + labelWidth;
        float labelX = button.x + (button.width - contentWidth) / 2f
                + QR_ICON_SIZE + QR_LABEL_GAP;
        return new Rectangle(labelX, button.y, labelWidth, button.height);
    }

    static void drawQrIcon(ShapeRenderer shapes, Rectangle button, Color color,
            float alpha) {
        drawQrIconBeforeLabel(shapes,
                button.x + QR_ICON_MARGIN + QR_ICON_SIZE + QR_LABEL_GAP,
                button.y + button.height / 2f, color, alpha);
    }

    static void drawQrIconBeforeLabel(ShapeRenderer shapes, float labelX,
            float centerY, Color color, float alpha) {
        GdxUiIconRenderer.draw(shapes, GdxUiIconRenderer.Icon.QR,
                labelX - QR_LABEL_GAP - QR_ICON_SIZE / 2f,
                centerY, QR_ICON_SIZE, color, alpha);
    }

    static void draw(ShapeRenderer shapes, float x, float y, float width,
            float height, Tone tone, boolean enabled, float hoverAmount,
            boolean pressed, float alpha) {
        float hover = Math.max(0f, Math.min(1f, hoverAmount));
        Color border = enabled
                ? resolveAccent(tone, hover, RESOLVED_ACCENT) : LINE;
        Color fill = fill(tone, enabled, pressed);
        drawMaterial(shapes, x, y, width, height, border, fill, enabled,
                hover, pressed ? 1f : 0f, alpha, true);
    }

    /** Compact icon material used inside an already framed toolbar. */
    static void drawBorderless(ShapeRenderer shapes, float x, float y,
            float width, float height, Tone tone, boolean enabled,
            float hoverAmount, boolean pressed, float alpha) {
        float hover = Math.max(0f, Math.min(1f, hoverAmount));
        drawMaterial(shapes, x, y, width, height,
                enabled ? resolveAccent(tone, hover, RESOLVED_ACCENT) : LINE,
                fill(tone, enabled, pressed), enabled, hover, pressed ? 1f : 0f, alpha,
                false);
    }

    /**
     * The same material used by dialogs, rendered with a caller-owned poker
     * palette. This keeps HUD action semantics without maintaining a second,
     * visually divergent button skin.
     */
    static void drawPalette(ShapeRenderer shapes, float x, float y,
            float width, float height, Color accent, float surfaceRed,
            float surfaceGreen, float surfaceBlue, float surfaceAlpha,
            boolean enabled, float hoverAmount, boolean pressed, float alpha) {
        drawPalette(shapes, x, y, width, height, accent, surfaceRed,
                surfaceGreen, surfaceBlue, surfaceAlpha, enabled, hoverAmount,
                pressed, alpha, null);
    }

    static void drawPalette(ShapeRenderer shapes, float x, float y,
            float width, float height, Color accent, float surfaceRed,
            float surfaceGreen, float surfaceBlue, float surfaceAlpha,
            boolean enabled, float hoverAmount, boolean pressed, float alpha,
            Color hoverAccent) {
        drawPalette(shapes, x, y, width, height, accent, surfaceRed,
                surfaceGreen, surfaceBlue, surfaceAlpha, enabled, hoverAmount,
                pressed ? 1f : 0f, alpha, hoverAccent);
    }

    static void drawPalette(ShapeRenderer shapes, float x, float y,
            float width, float height, Color accent, float surfaceRed,
            float surfaceGreen, float surfaceBlue, float surfaceAlpha,
            boolean enabled, float hoverAmount, float pressedAmount,
            float alpha, Color hoverAccent) {
        float hover = Math.max(0f, Math.min(1f, hoverAmount));
        CUSTOM_SURFACE.set(surfaceRed, surfaceGreen, surfaceBlue,
                surfaceAlpha);
        Color border = LINE;
        if (enabled) {
            border = hoverAccent == null
                    ? resolvePaletteAccent(accent, hover, RESOLVED_PALETTE_ACCENT)
                    : RESOLVED_PALETTE_ACCENT.set(accent).lerp(hoverAccent, hover);
        }
        drawMaterial(shapes, x, y, width, height,
                border, CUSTOM_SURFACE, enabled, hover,
                pressedAmount, alpha, true);
    }

    static void drawToggleIcon(Batch batch, Texture off, Texture on,
            float x, float y, float width, float height, Color tint,
            float amount, float alpha) {
        if (amount < 1f) {
            batch.setColor(tint.r, tint.g, tint.b, (1f - amount) * alpha);
            batch.draw(off, x, y, width, height);
        }
        if (amount > 0f) {
            batch.setColor(tint.r, tint.g, tint.b, amount * alpha);
            batch.draw(on, x, y, width, height);
        }
        batch.setColor(Color.WHITE);
    }

    private static void drawMaterial(ShapeRenderer shapes, float x, float y,
            float width, float height, Color border, Color fill,
            boolean enabled, float hover, float pressed, float alpha,
            boolean borderVisible) {
        // All depth stays inside the exact control silhouette. External drop
        // shadows create doubled or protruding corners when HUD buttons sit
        // edge-to-edge, especially on the light call/check material.
        shapes.setColor(fill.r, fill.g, fill.b, fill.a * alpha);
        roundedRect(shapes, x, y, width, height, 14f);
        GdxGlassBevel.draw(shapes, x, y, width, height, 14f,
                0.16f - 0.09f * pressed + 0.04f * hover,
                alpha);
        if (borderVisible || enabled && hover > 0.01f) {
            float thickness = 2f + hover;
            float inset = thickness * 0.5f;
            float borderAlpha = borderVisible
                    ? (enabled ? 1f : 0.55f) : hover;
            shapes.setColor(border.r, border.g, border.b,
                    borderAlpha * alpha);
            // One contour only. Hover brightens and thickens the semantic rim
            // inside the original silhouette without adding a second halo.
            roundedRectOutline(shapes, x + inset, y + inset,
                    width - 2f * inset, height - 2f * inset,
                    14f - inset, thickness);
        }
    }

    static Color labelColor(Tone tone, boolean enabled) {
        if (!enabled) return DISABLED;
        return tone == Tone.POSITIVE || tone == Tone.DANGER
                ? Color.WHITE : GOLD;
    }

    static Color resolveAccent(Tone tone, float hoverAmount, Color result) {
        float hover = Math.max(0f, Math.min(1f, hoverAmount));
        Color base = switch (tone) {
            case POSITIVE -> POSITIVE;
            case DANGER -> DANGER;
            case FEATURED -> GOLD;
            case NEUTRAL -> CYAN_DARK;
        };
        Color highlighted = switch (tone) {
            case POSITIVE -> POSITIVE_HOVER;
            case DANGER -> DANGER_HOVER;
            case FEATURED -> FEATURED_HOVER;
            case NEUTRAL -> CYAN;
        };
        return result.set(base).lerp(highlighted, hover);
    }

    static Color resolvePaletteAccent(Color accent, float hoverAmount,
            Color result) {
        float hover = Math.max(0f, Math.min(1f, hoverAmount));
        return result.set(accent).lerp(Color.WHITE, 0.24f * hover);
    }

    private static Color fill(Tone tone, boolean enabled, boolean pressed) {
        if (!enabled) return DISABLED_FILL;
        return switch (tone) {
            case POSITIVE -> pressed
                    ? POSITIVE_PRESSED_FILL : POSITIVE_FILL;
            case DANGER -> pressed ? DANGER_PRESSED_FILL : DANGER_FILL;
            case FEATURED -> pressed
                    ? FEATURED_PRESSED_FILL : FEATURED_FILL;
            case NEUTRAL -> pressed ? NEUTRAL_PRESSED_FILL : NEUTRAL_FILL;
        };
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
