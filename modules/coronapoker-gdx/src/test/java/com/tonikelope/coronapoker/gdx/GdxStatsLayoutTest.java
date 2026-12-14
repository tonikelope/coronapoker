package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Guards vertical ownership of the statistics header, selector and content. */
class GdxStatsLayoutTest {

    @Test
    void longListsReachTheLastClickableRowEvenAtHighRefreshRates() {
        int count = 10_000;
        float maximum = GdxFrontendScreen.statsPickerMaximumScroll(count);
        for (int fps : new int[]{30, 60, 120, 144, 240, 360}) {
            float step = GdxAnimationClock.blend(1f / fps, 14f);
            float scroll = maximum - 201f;
            for (int i = 0; i < fps * 3; i++) {
                scroll = GdxFrontendScreen.advanceScroll(scroll, maximum, step);
            }
            assertEquals(GdxFrontendScreen.STATS_PICKER_VIEW_BOTTOM,
                    GdxFrontendScreen.statsPickerRowY(count - 1, scroll), fps + " Hz");
            float target = maximum - 500f;
            assertEquals(scroll, GdxFrontendScreen.advanceScroll(scroll, target, 0f));
            for (int i = 0; i < fps * 3; i++) {
                scroll = GdxFrontendScreen.advanceScroll(scroll, target, step);
            }
            assertEquals(target, scroll, fps + " Hz");
        }
    }

    @Test
    void viewSelectorFitsBetweenHeaderAndContentWithoutOverlap() {
        float selectorTop = GdxFrontendScreen.STATS_MODE_SELECTOR_Y
                + GdxFrontendScreen.STATS_MODE_SELECTOR_HEIGHT;
        assertTrue(selectorTop
                        <= GdxFrontendScreen.STATS_VIEW_HEADER_SEPARATOR_Y - 4f,
                "the view selector must stay below the panel header");
        assertTrue(GdxFrontendScreen.STATS_MODE_SELECTOR_Y
                        >= GdxFrontendScreen.STATS_CONTENT_TOP + 4f,
                "the view selector must stay above charts and tables");
    }

    @Test
    void synchronizationControlsOwnTheGlobalHeaderWithoutOverlap() {
        float titleRight = 62f + 470f;
        float receiveRight = GdxFrontendScreen.STATS_SYNC_RECEIVE_X
                + GdxFrontendScreen.STATS_SYNC_RECEIVE_WIDTH;
        float shareRight = GdxFrontendScreen.STATS_SYNC_SHARE_GROUP_X
                + GdxFrontendScreen.STATS_SYNC_SHARE_GROUP_WIDTH;

        assertTrue(GdxFrontendScreen.STATS_SYNC_RECEIVE_X > titleRight);
        assertTrue(receiveRight
                < GdxFrontendScreen.STATS_SYNC_SHARE_GROUP_X);
        assertTrue(shareRight < 1610f,
                "the sharing group must not collide with Back");
        assertTrue(GdxFrontendScreen.STATS_SYNC_ROW_Y >= 940f,
                "sync controls belong to the persistent header");
    }

    @Test
    void pickerUsesPixelScrollingInsteadOfPages() {
        float maximum = GdxFrontendScreen.statsPickerMaximumScroll(207);
        assertTrue(maximum > 10_000f);
        assertEquals(0f, GdxFrontendScreen.statsPickerScrollAfterWheel(
                0f, maximum, -1f));
        float moved = GdxFrontendScreen.statsPickerScrollAfterWheel(
                0f, maximum, 1f);
        assertTrue(moved > GdxFrontendScreen.STATS_PICKER_ROW_STRIDE);
        assertEquals(maximum, GdxFrontendScreen.statsPickerScrollAfterWheel(
                maximum - 1f, maximum, 10f));
    }

    @Test
    void pickerCanCenterASelectedEntryAndPreservesRowSpacing() {
        float maximum = GdxFrontendScreen.statsPickerMaximumScroll(207);
        float scroll = GdxFrontendScreen.statsPickerScrollForSelection(
                120, maximum);
        assertTrue(scroll > 0f && scroll < maximum);
        assertEquals(GdxFrontendScreen.STATS_PICKER_ROW_STRIDE,
                GdxFrontendScreen.statsPickerRowY(7, scroll)
                        - GdxFrontendScreen.statsPickerRowY(8, scroll));
    }

    @Test
    void longResultTablesScrollWithoutTruncatingRows() {
        float maximum = GdxFrontendScreen.statsResultMaximumScroll(1000,
                48f);
        assertEquals(0f, GdxFrontendScreen.statsResultMaximumScroll(
                GdxFrontendScreen.STATS_RESULT_VISIBLE_ROWS, 48f));
        assertTrue(maximum > 40_000f);
        assertEquals(0f, GdxFrontendScreen.statsResultScrollAfterWheel(
                0f, maximum, 48f, -1f));
        assertEquals(maximum,
                GdxFrontendScreen.statsResultScrollAfterWheel(
                        maximum - 1f, maximum, 48f, 10f));
        assertEquals(48f, GdxFrontendScreen.statsResultRowY(
                593f, 7, 48f, 125f)
                        - GdxFrontendScreen.statsResultRowY(
                                593f, 8, 48f, 125f));
    }

    @Test
    void statsUnitsCardsAndPlayerListsRetainTheirInformation() {
        assertEquals("SEGUNDOS", GdxFrontendScreen.statsUnitHeader(
                "(SEGUNDOS)"));
        GdxFrontendScreen.StatsCardGlyph heart =
                GdxFrontendScreen.decodeStatsCard("10_C");
        assertEquals("10", heart.rank());
        assertEquals("♥", heart.suit());
        assertTrue(heart.red());
        GdxFrontendScreen.StatsCardGlyph spade =
                GdxFrontendScreen.decodeStatsCard("AP");
        assertEquals("A", spade.rank());
        assertEquals("♠", spade.suit());
        assertTrue(!spade.red());
        assertEquals(0f, GdxFrontendScreen.statsSummaryPlayersMaximum(2));
        assertTrue(GdxFrontendScreen.statsSummaryPlayersMaximum(10) > 0f);
    }

    @Test
    void chartZoomChangesGeometryAndPanReachesBothCanvasEdges() {
        assertEquals(50f, GdxFrontendScreen.statsChartCanvasCoordinate(
                50f, 100f, 1f, 0.5f));
        assertEquals(0f, GdxFrontendScreen.statsChartCanvasCoordinate(
                0f, 100f, 2f, 0f));
        assertEquals(100f, GdxFrontendScreen.statsChartCanvasCoordinate(
                100f, 100f, 2f, 1f));
        assertEquals(25f, GdxFrontendScreen.statsChartCanvasCoordinate(
                0f, 100f, 0.5f, 0f));
    }

    @Test
    void verticalChartScrollUsesConventionalTopToBottomDirection() {
        assertEquals(100f,
                GdxFrontendScreen.statsChartCanvasVerticalCoordinate(
                        100f, 100f, 2f, 0f));
        assertEquals(0f,
                GdxFrontendScreen.statsChartCanvasVerticalCoordinate(
                        0f, 100f, 2f, 1f));
    }
}
