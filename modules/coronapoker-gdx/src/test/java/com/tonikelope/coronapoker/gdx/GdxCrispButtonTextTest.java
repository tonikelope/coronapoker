package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.BitmapFont.BitmapFontData;
import com.badlogic.gdx.graphics.g2d.BitmapFont.Glyph;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.TextureRegion;

import java.util.List;
import org.junit.jupiter.api.Test;

final class GdxCrispButtonTextTest {

    @Test
    void callCostDropsOnlyAsManyFractionalZerosAsTheWidthRequires() {
        BitmapFont large = amountFont(10);
        BitmapFont small = amountFont(5);
        GdxCrispButtonText.FontTiers tiers =
                new GdxCrispButtonText.FontTiers(large, small);
        GlyphLayout glyph = new GlyphLayout();
        GdxCrispButtonText.Result result = new GdxCrispButtonText.Result();

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+0.30", 50, 10, tiers, result);
        assertEquals("+0.30", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+0.30", 40, 10, tiers, result);
        assertEquals("+0.3", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+10.00", 50, 10, tiers, result);
        assertEquals("+10", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+10.00", 30, 10, tiers, result);
        assertEquals("+10", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveWithinBox(
                glyph, "+0.30", 40, 10, tiers, result);
        assertEquals("+0.30", result.text());
        assertSame(small, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+0.30", 40, 10, tiers, result);
        assertEquals("+0.3", result.text());
        assertSame(large, result.font());
    }

    @Test
    void callCostKeepsMeaningfulDigitsAndFitsTheHeight() {
        BitmapFont large = amountFont(10);
        BitmapFont small = amountFont(5);
        GdxCrispButtonText.FontTiers tiers =
                new GdxCrispButtonText.FontTiers(large, small);
        GlyphLayout glyph = new GlyphLayout();
        GdxCrispButtonText.Result result = new GdxCrispButtonText.Result();

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+0.03", 40, 10, tiers, result);
        assertEquals("+0.03", result.text());
        assertSame(small, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+0.30", 40, 5, tiers, result);
        assertEquals("+0.30", result.text());
        assertSame(small, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+0.30", 20, 5, tiers, result);
        assertEquals("+0.3", result.text());
        assertSame(small, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "+10", 20, 10, tiers, result);
        assertEquals("+10", result.text());
        assertSame(small, result.font());
    }

    @Test
    void fitsAmountsInsideActionLabelsAndCountersWithMultipleValues() {
        BitmapFont large = amountFont(10);
        BitmapFont small = amountFont(5);
        GdxCrispButtonText.FontTiers tiers =
                new GdxCrispButtonText.FontTiers(large, small);
        GlyphLayout glyph = new GlyphLayout();
        GdxCrispButtonText.Result result = new GdxCrispButtonText.Result();

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "IR (+0.30)", 100, 10, tiers, result);
        assertEquals("IR (+0.30)", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "IR (+0.30)", 90, 10, tiers, result);
        assertEquals("IR (+0.3)", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "0.10 / 0.20", 100, 10, tiers, result);
        assertEquals("0.10 / 0.2", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "0.10 / 0.20", 90, 10, tiers, result);
        assertEquals("0.1 / 0.2", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "9.50 + 10", 80, 10, tiers, result);
        assertEquals("9.5 + 10", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(
                glyph, "9.50 + 10", 70, 10, tiers, result);
        assertEquals("9.50 + 10", result.text());
        assertSame(small, result.font());
    }

    @Test
    void appliesTheSelectedZeroPolicyBeforeChoosingTheFont() {
        BitmapFont large = amountFont(10);
        BitmapFont small = amountFont(5);
        var tiers = new GdxCrispButtonText.FontTiers(large, small);
        var glyph = new GlyphLayout();
        var result = new GdxCrispButtonText.Result();

        GdxCrispButtonText.resolveAmountWithinBox(glyph, "+0.30", 50, 10, tiers,
                result, GdxChipAmountText.ZeroMode.NEVER);
        assertEquals("+0.3", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(glyph, "+0.30", 40, 10, tiers,
                result, GdxChipAmountText.ZeroMode.IF_SPACE);
        assertEquals("+0.3", result.text());
        assertSame(large, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(glyph, "+0.30", 40, 10, tiers,
                result, GdxChipAmountText.ZeroMode.ALWAYS);
        assertEquals("+0.30", result.text());
        assertSame(small, result.font());

        GdxCrispButtonText.resolveAmountWithinBox(glyph, "+10.00", 30, 10, tiers,
                result, GdxChipAmountText.ZeroMode.ALWAYS);
        assertEquals("+10", result.text());
        assertSame(large, result.font());
    }

    private static BitmapFont amountFont(int size) {
        BitmapFontData data = new BitmapFontData();
        data.capHeight = size;
        BitmapFont font = new BitmapFont(data, new TextureRegion(), false);
        for (char character : "+.0123456789 IR()/KMB".toCharArray()) {
            Glyph glyph = new Glyph();
            glyph.id = character;
            glyph.width = size;
            glyph.xadvance = size;
            data.setGlyph(character, glyph);
        }
        return font;
    }

    @Test
    void counterDigitsStayInTheirColumnsWhenTheWidthOrTheVisibleCentsChange() {
        BitmapFont font = amountFont(10);
        var one = font.getData().getGlyph('1');
        one.width = 4;
        one.xadvance = 6;
        one.xoffset = 1;
        GlyphLayout layout = new GlyphLayout();
        var counter = new GdxCrispButtonText.RollingAmount("143.58", true);
        layout.setText(font, "143.58");
        counter.align(font, layout, "143.58", 100f);
        float finalUnits = unitsCenter(layout, "143.58");
        for (String amount : List.of("9.99", "120.41", "121.8", "130", "143.58")) {
            layout.setText(font, amount);
            counter.align(font, layout, amount, 100f);
            assertEquals(finalUnits, unitsCenter(layout, amount), .001f);
            assertEquals(amount.length(), layout.runs.first().glyphs.size);
        }
        assertEquals(6, one.xadvance);
        layout.setText(font, "1.25");
        float original = layout.width;
        counter.align(font, layout, "1.25", 42f);
        assertEquals(original, layout.width);
    }

    private static float unitsCenter(GlyphLayout layout, String amount) {
        var run = layout.runs.first();
        float pen = -layout.width / 2f;
        int units = (amount.contains(".") ? amount.indexOf('.') : amount.length()) - 1;
        for (int i = 0; i <= units; i++) pen += run.xAdvances.get(i);
        var glyph = run.glyphs.get(units);
        return pen + glyph.xoffset + glyph.width / 2f;
    }

    @Test
    void disappearingCentsLeaveTheWholeAmountExactlyWhereItWas() {
        var font = amountFont(10);
        var one = font.getData().getGlyph('1');
        one.width = 4;
        one.xadvance = 6;
        one.xoffset = 1;
        for (String result : List.of("1", "50", "111", "11.1", "11.10")) {
            var counter = new GdxCrispButtonText.RollingAmount(result, false);
            var expected = new GlyphLayout(font, result);
            counter.align(font, expected, result, 200f);
            String prior = result.contains(".") ? "11.11" : result + ".01";
            var rolling = new GlyphLayout(font, prior);
            counter.align(font, rolling, prior, 200f);
            assertEquals(unitsCenter(expected, result), unitsCenter(rolling, prior), .001f, result);
            rolling.setText(font, result);
            counter.align(font, rolling, result, 200f);
            assertEquals(expected.width, rolling.width);
            assertEquals(expected.runs.first().xAdvances, rolling.runs.first().xAdvances);
        }
    }

    @Test
    void aWideZeroNeverPushesItsNeighboursOrCausesALastFrameSnap() {
        var font = amountFont(10);
        var one = font.getData().getGlyph('1');
        one.width = 4;
        one.xadvance = 6;
        one.xoffset = -1;
        for (String unit : List.of("", "K", "M", "B")) {
            var counter = new GdxCrispButtonText.RollingAmount("11.11" + unit, false);
            var layout = new GlyphLayout();
            for (String value : List.of("60.06", "51.16", "50.06", "11.12", "11.11", "11.11")) {
                layout.setText(font, value + unit);
                counter.align(font, layout, value + unit, 200f);
                var run = layout.runs.first();
                float pen = -layout.width / 2f;
                float left = 0f, right = Float.NEGATIVE_INFINITY;
                for (int i = 0; i < run.glyphs.size; i++) {
                    var g = run.glyphs.get(i);
                    pen += run.xAdvances.get(i);
                    if (i == 0) left = pen + g.xoffset;
                    assertTrue(pen + g.xoffset >= right, "Overlapping digits");
                    right = pen + g.xoffset + g.width;
                    assertEquals(10f * (i - 2) - (unit.isEmpty() ? 0f : 6.5f),
                            right - .5f * g.width, .001f);
                }
                if (value.equals("11.11")) assertEquals(-left, right, .001f);
            }
        }
    }

    @Test
    void fullCarryCentersThePreviousValueAndTheResultIndependently() {
        var font = amountFont(10);
        var counter = new GdxCrispButtonText.RollingAmount("100", true);
        for (String text : List.of("99.99", "100")) {
            var layout = new GlyphLayout(font, text);
            float original = layout.width;
            counter.align(font, layout, text, 200f);
            assertEquals(original, layout.width);
        }
    }

    @Test
    void snapsTheWorldCoordinateToAReal1440pFramebufferPixel() {
        float snapped = GdxCrispButtonText.snapWorldCoordinate(
                100.25f, 0f, 2560f, 1920f);

        assertEquals(100.5f, snapped, 0.0001f);
        assertEquals(134f, snapped * 2560f / 1920f, 0.0001f);
    }

    @Test
    void respectsViewportOffsetsAnd1080pOneToOneMapping() {
        assertEquals(100f, GdxCrispButtonText.snapWorldCoordinate(
                100.4f, 12f, 1920f, 1920f), 0.0001f);
    }

    @Test
    void snapsAgainstPhysicalPixelsWhenWindowsUsesDisplayScaling() {
        float snapped = GdxCrispButtonText.snapWorldCoordinate(
                100.25f, 0f, 1920f, 1920f, 4f / 3f);

        assertEquals(100.5f, snapped, 0.0001f);
        assertEquals(134f, snapped * 4f / 3f, 0.0001f);
    }

    @Test
    void invalidViewportMetricsLeaveTheCoordinateUntouched() {
        assertEquals(100.25f, GdxCrispButtonText.snapWorldCoordinate(
                100.25f, 0f, 0f, 1920f));
    }
}
