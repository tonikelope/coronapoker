package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.utils.viewport.Viewport;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Native-size button typography and physical-pixel alignment helpers. */
final class GdxCrispButtonText {

    private static final int FIT_WIDTH = 1;
    private static final int FIT_BOX = 2;
    private static final int FIT_WRAPPED = 3;
    private static final int FIT_AMOUNT_BOX = 4;
    private static final int FIT_CACHE_CAPACITY = 64;
    private static final int GROUP_CACHE_CAPACITY = 8;

    private GdxCrispButtonText() {
    }

    /**
     * Font tiers are built only when the adaptive atlases are rebuilt.  Draw
     * calls therefore do not allocate arrays while looking for a native size.
     */
    static final class FontTiers {

        private final BitmapFont[] fonts;
        /*
         * Direct-mapped, allocation-free render cache. FontTiers is rebuilt
         * whenever physical density changes, so cached decisions can never
         * outlive the atlases whose metrics produced them.
         */
        private final String[] cachedText = new String[FIT_CACHE_CAPACITY];
        private final String[] cachedFittedText = new String[FIT_CACHE_CAPACITY];
        private final int[] cachedMode = new int[FIT_CACHE_CAPACITY];
        private final int[] cachedFirst = new int[FIT_CACHE_CAPACITY];
        private final int[] cachedSecond = new int[FIT_CACHE_CAPACITY];
        private final int[] cachedAuxiliary = new int[FIT_CACHE_CAPACITY];
        private final BitmapFont[] cachedFont =
                new BitmapFont[FIT_CACHE_CAPACITY];
        private final String[][] cachedGroupText =
                new String[GROUP_CACHE_CAPACITY][];
        private final int[] cachedGroupWidth =
                new int[GROUP_CACHE_CAPACITY];
        private final int[] cachedGroupHeight =
                new int[GROUP_CACHE_CAPACITY];
        private final BitmapFont[] cachedGroupFont =
                new BitmapFont[GROUP_CACHE_CAPACITY];

        FontTiers(BitmapFont... candidates) {
            Objects.requireNonNull(candidates, "candidates");
            fonts = Arrays.stream(candidates)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toArray(BitmapFont[]::new);
            if (fonts.length == 0) {
                throw new IllegalArgumentException("At least one font is required");
            }
        }

        BitmapFont nextLarger(BitmapFont font) {
            for (int index = 1; index < fonts.length; index++) {
                if (fonts[index] == font) return fonts[index - 1];
            }
            return font;
        }

        /**
         * Builds a semantic family headed by {@code preferred}; only smaller
         * native atlases may follow it. The renderer can therefore fit text
         * without ever magnifying or fractionally shrinking glyph textures.
         */
        static FontTiers atOrBelow(BitmapFont preferred,
                BitmapFont... candidates) {
            Objects.requireNonNull(preferred, "preferred");
            List<BitmapFont> smaller = new ArrayList<>();
            Arrays.stream(candidates)
                    .filter(Objects::nonNull)
                    .filter(candidate -> candidate != preferred)
                    .filter(candidate -> candidate.getCapHeight()
                            < preferred.getCapHeight() - 0.01f)
                    .distinct()
                    .sorted(Comparator.comparingDouble(
                            BitmapFont::getCapHeight).reversed())
                    .forEach(smaller::add);
            BitmapFont[] family = new BitmapFont[smaller.size() + 1];
            family[0] = preferred;
            for (int index = 0; index < smaller.size(); index++) {
                family[index + 1] = smaller.get(index);
            }
            return new FontTiers(family);
        }

        private int cachedSlot(int mode, String text, float first, float second,
                int auxiliary) {
            int firstBits = Float.floatToIntBits(first);
            int secondBits = Float.floatToIntBits(second);
            int slot = fitCacheSlot(mode, text, firstBits, secondBits,
                    auxiliary);
            return cachedMode[slot] == mode
                    && cachedFirst[slot] == firstBits
                    && cachedSecond[slot] == secondBits
                    && cachedAuxiliary[slot] == auxiliary
                    && text.equals(cachedText[slot])
                            ? slot : -1;
        }

        BitmapFont cached(int mode, String text, float first, float second,
                int auxiliary) {
            int slot = cachedSlot(mode, text, first, second, auxiliary);
            return slot < 0 ? null : cachedFont[slot];
        }

        void cache(int mode, String text, float first, float second,
                int auxiliary, BitmapFont font) {
            cache(mode, text, first, second, auxiliary, font, text);
        }

        private void cache(int mode, String text, float first, float second,
                int auxiliary, BitmapFont font, String fittedText) {
            int firstBits = Float.floatToIntBits(first);
            int secondBits = Float.floatToIntBits(second);
            int slot = fitCacheSlot(mode, text, firstBits, secondBits,
                    auxiliary);
            cachedMode[slot] = mode;
            cachedText[slot] = text;
            cachedFittedText[slot] = fittedText;
            cachedFirst[slot] = firstBits;
            cachedSecond[slot] = secondBits;
            cachedAuxiliary[slot] = auxiliary;
            cachedFont[slot] = font;
        }

        BitmapFont cachedGroup(String[] values, float width, float height) {
            int widthBits = Float.floatToIntBits(width);
            int heightBits = Float.floatToIntBits(height);
            int slot = groupCacheSlot(values, widthBits, heightBits);
            return cachedGroupWidth[slot] == widthBits
                    && cachedGroupHeight[slot] == heightBits
                    && Arrays.equals(values, cachedGroupText[slot])
                            ? cachedGroupFont[slot] : null;
        }

        void cacheGroup(String[] values, float width, float height,
                BitmapFont font) {
            int widthBits = Float.floatToIntBits(width);
            int heightBits = Float.floatToIntBits(height);
            int slot = groupCacheSlot(values, widthBits, heightBits);
            cachedGroupText[slot] = values.clone();
            cachedGroupWidth[slot] = widthBits;
            cachedGroupHeight[slot] = heightBits;
            cachedGroupFont[slot] = font;
        }

        private static int fitCacheSlot(int mode, String text, int first,
                int second, int auxiliary) {
            int hash = 31 * (31 * (31 * (31 * mode + text.hashCode())
                    + first) + second) + auxiliary;
            hash ^= hash >>> 16;
            return hash & (FIT_CACHE_CAPACITY - 1);
        }

        private static int groupCacheSlot(String[] values, int width,
                int height) {
            int hash = 31 * (31 * Arrays.hashCode(values) + width) + height;
            hash ^= hash >>> 16;
            return hash & (GROUP_CACHE_CAPACITY - 1);
        }
    }

    /** Mutable scratch result, owned by one renderer and reused every frame. */
    static final class Result {

        private BitmapFont font;
        private String text = "";

        BitmapFont font() {
            return font;
        }

        String text() {
            return text;
        }
    }

    /**
     * Selects a pre-rasterized tier at scale 1.  The preferred safe area may
     * relax to its hard minimum before the next smaller atlas is selected.
     * Text is never texture-scaled or shortened: the smallest native tier is
     * the hard fallback when no larger atlas fits.
     */
    static void resolve(GlyphLayout glyph, String value, float buttonWidth,
            FontTiers tiers, Result result) {
        float preferredWidth = GdxUiButtonStyle.labelContentWidth(buttonWidth);
        float nativeWidth = GdxUiButtonStyle.nativeLabelContentWidth(buttonWidth);
        resolveAgainstWidths(glyph, value, preferredWidth, nativeWidth,
                tiers, result);
    }

    /** Uses a content box whose icon and outer padding are already removed. */
    static void resolveWithinContentWidth(GlyphLayout glyph, String value,
            float contentWidth, FontTiers tiers, Result result) {
        float available = Math.max(0f, contentWidth);
        resolveAgainstWidths(glyph, value, available, available,
                tiers, result);
    }

    /**
     * Selects the largest pre-rasterized tier which fits both dimensions.
     * No BitmapFont scale is changed and the label is never shortened. The
     * caller must provide a native tier small enough for its layout contract.
     */
    static void resolveWithinBox(GlyphLayout glyph, String value,
            float contentWidth, float contentHeight, FontTiers tiers,
            Result result) {
        resolveWithinBox(glyph, value, contentWidth, contentHeight, tiers,
                result, FIT_BOX);
    }

    /** Tries removing fractional zeros one at a time before a smaller tier. */
    static void resolveAmountWithinBox(GlyphLayout glyph, String value,
            float contentWidth, float contentHeight, FontTiers tiers,
            Result result) {
        resolveAmountWithinBox(glyph, value, contentWidth, contentHeight, tiers,
                result, GdxChipAmountText.ZeroMode.IF_SPACE);
    }

    static void resolveAmountWithinBox(GlyphLayout glyph, String value,
            float contentWidth, float contentHeight, FontTiers tiers,
            Result result, GdxChipAmountText.ZeroMode mode) {
        String text = mode.display(Objects.requireNonNullElse(value, ""));
        resolveFormattedAmountWithinBox(glyph, text, contentWidth, contentHeight, tiers, result, mode);
    }

    /** Center one grid on the visible result. Each digit stays in its own
     * column throughout the roll and all blinks, even next to a narrow 1. */
    static final class RollingAmount {
        private final String result, template;
        private BitmapFont measured;
        private char unit;
        private float pitch, point, unitWidth, origin, width;

        RollingAmount(String result, boolean increasing) {
            this.result = result;
            // A final carry replaces every digit. Center 99.99 before 100
            // instead of parking the whole counter to the right of the title.
            template = increasing ? switch (result) {
                case "1" -> "0.99";
                case "10" -> "9.99";
                case "100" -> "99.99";
                default -> result;
            } : result;
        }

        private static char suffix(String text) {
            char c = text.charAt(text.length() - 1);
            return c == 'K' || c == 'M' || c == 'B' ? c : 0;
        }

        // Column zero is the units digit, one is the decimal point.
        private float center(int column) {
            if (column <= 0) return column * pitch;
            if (column == 1) return (pitch + point) * .5f;
            return (column - 1) * pitch + point;
        }

        private boolean measure(BitmapFont font, char suffix) {
            var data = font.getData();
            float widest = 0f;
            for (char c = '0'; c <= '9'; c++) {
                var g = data.getGlyph(c);
                if (g == null) return false;
                widest = Math.max(widest, g.width * data.scaleX);
            }
            var dot = data.getGlyph('.');
            if (dot == null || (suffix != 0 && data.getGlyph(suffix) == null)) return false;
            // If the roll crosses a denomination, reserve its full precision
            // until the final denomination is reached.
            String target = suffix(template) == suffix ? template : switch (suffix) {
                case 'K' -> "000.00000K";
                case 'M' -> "000.00000000M";
                case 'B' -> "000.00000000000B";
                default -> "000.00";
            };
            int length = target.length() - (suffix == 0 ? 0 : 1);
            int decimal = target.indexOf('.');
            if (decimal < 0) decimal = length;
            pitch = widest;
            point = Math.max(dot.width, dot.xadvance) * data.scaleX;
            unitWidth = suffix == 0 ? 0f : data.getGlyph(suffix).width * data.scaleX;
            origin = data.getGlyph(target.charAt(0)).width * data.scaleX * .5f - center(1 - decimal);
            width = origin + center(length - decimal) + (suffix == 0
                    ? data.getGlyph(target.charAt(length - 1)).width * data.scaleX * .5f
                    : pitch * .5f + unitWidth);
            measured = font;
            unit = suffix;
            return true;
        }

        void align(BitmapFont font, GlyphLayout layout, String text, float availableWidth) {
            if (layout.runs.size != 1 || text.isEmpty()) return;
            if (!template.equals(result) && text.equals(result)) return;
            var run = layout.runs.first();
            if (run.glyphs.size != text.length()) return;
            char suffix = suffix(text);
            if ((font != measured || suffix != unit) && !measure(font, suffix)) return;
            int length = text.length() - (unit == 0 ? 0 : 1);
            int decimal = text.indexOf('.');
            if (decimal < 0) decimal = length;
            float left = origin + center(1 - decimal) - pitch * .5f;
            float right = origin + center(length - decimal) + pitch * .5f + unitWidth;
            if (width - 2f * left > availableWidth || 2f * right - width > availableWidth) return;

            float pen = 0f;
            float scale = font.getData().scaleX;
            for (int i = 0; i < text.length(); i++) {
                var g = run.glyphs.get(i);
                float mid = i == length ? right - unitWidth * .5f : origin + center(i + 1 - decimal);
                float x = mid - (g.xoffset + g.width * .5f) * scale;
                run.xAdvances.set(i, x - pen);
                pen = x;
            }
            layout.width = width;
        }
    }

    static void resolveFormattedAmountWithinBox(GlyphLayout glyph, String text,
            float contentWidth, float contentHeight, FontTiers tiers,
            Result result, GdxChipAmountText.ZeroMode mode) {
        resolveWithinBox(glyph, text, contentWidth, contentHeight, tiers, result,
                mode == GdxChipAmountText.ZeroMode.IF_SPACE ? FIT_AMOUNT_BOX : FIT_BOX);
    }

    private static void resolveWithinBox(GlyphLayout glyph, String value,
            float contentWidth, float contentHeight, FontTiers tiers,
            Result result, int mode) {
        Objects.requireNonNull(glyph, "glyph");
        Objects.requireNonNull(tiers, "tiers");
        Objects.requireNonNull(result, "result");
        String text = Objects.requireNonNullElse(value, "");
        float width = Math.max(0f, contentWidth);
        float height = Math.max(0f, contentHeight);
        int slot = tiers.cachedSlot(mode, text, width, height, 0);
        if (slot >= 0) {
            result.font = tiers.cachedFont[slot];
            result.text = tiers.cachedFittedText[slot];
            return;
        }
        for (BitmapFont font : tiers.fonts) {
            glyph.setText(font, text);
            if (glyph.height > height) continue;
            String candidate = text;
            while (mode == FIT_AMOUNT_BOX && glyph.width > width) {
                String shorter = GdxChipAmountText.removeLastFractionalZero(candidate);
                if (shorter.equals(candidate)) break;
                candidate = shorter;
                glyph.setText(font, candidate);
            }
            if (glyph.width <= width) {
                tiers.cache(mode, text, width, height, 0, font, candidate);
                result.font = font;
                result.text = candidate;
                return;
            }
        }
        BitmapFont smallest = tiers.fonts[tiers.fonts.length - 1];
        tiers.cache(mode, text, width, height, 0, smallest);
        result.font = smallest;
        result.text = text;
    }

    /**
     * Chooses one native tier shared by a group of labels. This keeps paired
     * captions optically identical without scaling either atlas.
     */
    static BitmapFont resolveAllWithinBox(GlyphLayout glyph, String[] values,
            float contentWidth, float contentHeight, FontTiers tiers) {
        Objects.requireNonNull(glyph, "glyph");
        Objects.requireNonNull(values, "values");
        Objects.requireNonNull(tiers, "tiers");
        float width = Math.max(0f, contentWidth);
        float height = Math.max(0f, contentHeight);
        BitmapFont cached = tiers.cachedGroup(values, width, height);
        if (cached != null) return cached;
        for (BitmapFont font : tiers.fonts) {
            boolean fits = true;
            for (String value : values) {
                glyph.setText(font, Objects.requireNonNullElse(value, ""));
                if (glyph.width > width || glyph.height > height) {
                    fits = false;
                    break;
                }
            }
            if (fits) {
                tiers.cacheGroup(values, width, height, font);
                return font;
            }
        }
        BitmapFont smallest = tiers.fonts[tiers.fonts.length - 1];
        tiers.cacheGroup(values, width, height, smallest);
        return smallest;
    }

    /** Native-tier equivalent of wrapped text fitting. */
    static void resolveWrapped(GlyphLayout glyph, String value, Color color,
            float contentWidth, float contentHeight, int alignment,
            FontTiers tiers, Result result) {
        Objects.requireNonNull(glyph, "glyph");
        Objects.requireNonNull(color, "color");
        Objects.requireNonNull(tiers, "tiers");
        Objects.requireNonNull(result, "result");
        String text = Objects.requireNonNullElse(value, "");
        float width = Math.max(1f, contentWidth);
        float height = Math.max(0f, contentHeight);
        BitmapFont cached = tiers.cached(FIT_WRAPPED, text, width, height,
                alignment);
        if (cached != null) {
            result.font = cached;
            result.text = text;
            return;
        }
        for (BitmapFont font : tiers.fonts) {
            glyph.setText(font, text, color, width, alignment, true);
            if (glyph.height <= height) {
                tiers.cache(FIT_WRAPPED, text, width, height, alignment, font);
                result.font = font;
                result.text = text;
                return;
            }
        }
        BitmapFont smallest = tiers.fonts[tiers.fonts.length - 1];
        tiers.cache(FIT_WRAPPED, text, width, height, alignment, smallest);
        result.font = smallest;
        result.text = text;
    }

    private static void resolveAgainstWidths(GlyphLayout glyph, String value,
            float preferredWidth, float nativeWidth, FontTiers tiers,
            Result result) {
        Objects.requireNonNull(glyph, "glyph");
        Objects.requireNonNull(tiers, "tiers");
        Objects.requireNonNull(result, "result");
        String text = Objects.requireNonNullElse(value, "");
        BitmapFont cached = tiers.cached(FIT_WIDTH, text, preferredWidth,
                nativeWidth, 0);
        if (cached != null) {
            result.font = cached;
            result.text = text;
            return;
        }
        for (BitmapFont font : tiers.fonts) {
            glyph.setText(font, text);
            if (glyph.width <= preferredWidth || glyph.width <= nativeWidth) {
                tiers.cache(FIT_WIDTH, text, preferredWidth, nativeWidth, 0,
                        font);
                result.font = font;
                result.text = text;
                return;
            }
        }
        BitmapFont smallest = tiers.fonts[tiers.fonts.length - 1];
        tiers.cache(FIT_WIDTH, text, preferredWidth, nativeWidth, 0,
                smallest);
        result.font = smallest;
        result.text = text;
    }

    static float snapX(float worldX, Viewport viewport) {
        return GdxPixelText.snapX(worldX, viewport);
    }

    static float snapY(float worldY, Viewport viewport) {
        return GdxPixelText.snapY(worldY, viewport);
    }

    static float snapWorldCoordinate(float worldCoordinate, float screenOrigin,
            float screenExtent, float worldExtent) {
        return GdxPixelText.snapWorldCoordinate(worldCoordinate, screenOrigin,
                screenExtent, worldExtent);
    }

    static float snapWorldCoordinate(float worldCoordinate, float screenOrigin,
            float screenExtent, float worldExtent, float physicalPixelScale) {
        return GdxPixelText.snapWorldCoordinate(worldCoordinate, screenOrigin,
                screenExtent, worldExtent, physicalPixelScale);
    }
}
