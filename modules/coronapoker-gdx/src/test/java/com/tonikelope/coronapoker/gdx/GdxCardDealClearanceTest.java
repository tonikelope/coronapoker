/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.GdxNativesLoader;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class GdxCardDealClearanceTest {
    private static final float WIDTH = 1920f;
    private static final float HEIGHT = 1080f;
    private static final float BOARD_Y = HEIGHT * .52f;
    private static final float ASPECT = 88f / 63f;
    private static final float BOARD_CARD = 140f;
    private static final float CAMERA_CENTER = BOARD_Y + BOARD_CARD * ASPECT * .14f;
    private static final float POCKET_CARD = 184f; // Oversized stress case, also test the live board width.
    private static final float REST = .72f;
    private static final float DIAMETER = GdxTableChipRack.diameter(BOARD_CARD);
    private static final int[][] RACK_HEIGHTS = {
        {1, 5, 0, 0, 4, 0, 0, 0, 0},
        {10, 3, 8, 10, 4, 6, 10, 0, 0},
        {10, 10, 10, 10, 10, 10, 10, 10, 10},
        {16, 26, 14, 21, 35, 14, 21, 26, 16}
    };

    @Test
    void perspectiveReservesTheCornerWithoutMovingFlatSeatsOrDetachingCards() {
        for (int count = 2; count <= 10; count++) {
            float[][] anchors = CoronaPokerGdxTable.createSeatAnchors(count);
            for (float aspect : new float[]{1242f / 923f, ASPECT, 1.5f, 2f, 3f}) {
                float half = CoronaPokerGdxTable.rivalHandEnvelope(aspect).height * .5f;
                float projected = CoronaPokerGdxTable.perspectiveRivalHalfHeight(count, HEIGHT, half);
                if (aspect <= ASPECT) assertEquals(half, projected);
                for (int i = 1; i < count; i++) {
                    assertEquals(anchors[i][0] * WIDTH, CoronaPokerGdxTable.seatAnchorX(i, count, WIDTH, 0f));
                    assertEquals(WIDTH, CoronaPokerGdxTable.seatAnchorX(i, count, WIDTH, 1f)
                            + CoronaPokerGdxTable.seatAnchorX(count - i, count, WIDTH, 1f), .001f);
                    float flat = CoronaPokerGdxTable.adjustedRivalSeatY(anchors[i][1] * HEIGHT, HEIGHT, aspect);
                    assertEquals(flat, CoronaPokerGdxTable.rivalSeatY(i, count, HEIGHT, half, 0f));
                    float tilted = CoronaPokerGdxTable.rivalSeatY(i, count, HEIGHT, half, 1f);
                    assertEquals(tilted, CoronaPokerGdxTable.rivalSeatY(count - i, count, HEIGHT, half, 1f), .001f);
                    assertEquals((flat + tilted) * .5f,
                            CoronaPokerGdxTable.rivalSeatY(i, count, HEIGHT, half, .5f), .001f);
                    if (anchors[i][0] < .16f) {
                        assertTrue(tilted + projected - 22f < .83f * HEIGHT);
                    }
                    if (count >= 9 && (i == 2 || i == 3)) {
                        float below = CoronaPokerGdxTable.rivalSeatY(i - 1, count, HEIGHT, half, 1f);
                        assertTrue(tilted - below >= 162f + projected - 22f + 8f - .001f);
                    }
                }
            }
        }
    }

    @Test
    void clearsBothRacksFromEveryDealerSeatAtEveryTableSize() {
        GdxNativesLoader.load();
        GdxPerspectiveTable table = new GdxPerspectiveTable(4);
        table.layout(WIDTH, HEIGHT, CAMERA_CENTER);
        for (int players = 2; players <= 10; players++) {
            float[][] anchors = CoronaPokerGdxTable.createSeatAnchors(players);
            float handScreenY = anchors[0][1] * HEIGHT + 102f + 60f;
            float handZ = CAMERA_CENTER - table.layoutBoardAt(WIDTH * .5f, handScreenY).y;
            for (int dealer = 0; dealer < players; dealer++) {
                float screenX = CoronaPokerGdxTable.seatAnchorX(dealer, players, WIDTH, 1f);
                float screenY = anchors[dealer][1] * HEIGHT;
                if (dealer != 0) {
                    screenX = Math.max(151f, Math.min(WIDTH - 151f, screenX)) - 91f;
                    screenY = CoronaPokerGdxTable.rivalSeatY(dealer, players, HEIGHT,
                            CoronaPokerGdxTable.rivalHandEnvelope(ASPECT).height * .5f, 1f);
                }
                for (int layout = 0; layout < RACK_HEIGHTS.length; layout++) {
                    List<GdxCardDealMotion.Pile> piles = racks(handZ, layout);
                    for (int slot = 0; slot < 5; slot++) {
                        Vector3 target = new Vector3((slot - 2f) * (BOARD_CARD + 18f),
                                0f, 0f);
                        verify(table, screenX, screenY, target, BOARD_CARD, slot, 0f, true, piles,
                                players + "/" + dealer + " board " + slot + " layout " + layout);
                    }
                    for (float width : new float[]{BOARD_CARD, POCKET_CARD}) {
                        for (int slot = 0; slot < 2; slot++) {
                            Vector3 target = new Vector3((slot == 0 ? .18f : -.18f) * width,
                                    GdxPerspectiveTable.pocketLayerHeight(slot, width), handZ);
                            verify(table, screenX, screenY, target, width, slot,
                                    slot == 0 ? -3f : 3f, false, piles,
                                    players + "/" + dealer + " pocket " + slot + " width " + width + " layout " + layout);
                        }
                    }
                }
            }
        }
    }

    @Test
    void avoidsTallAndLateObstaclesAndKeepsTheDirectMotionIfClear() {
        Vector3 from = new Vector3(-500f, 7.7f, 0f);
        Vector3 to = new Vector3(500f, 0f, 0f);
        var bounds = new GdxCardDealMotion.Bounds(-850f, 850f, -500f, 500f);
        var clear = List.of(new GdxCardDealMotion.Pile(0f, -350f, 45f, 500f));
        var unobstructed = GdxCardDealMotion.plan(from, to, BOARD_CARD, BOARD_CARD * ASPECT,
                -18f, 0f, REST, clear, bounds);
        assertEquals(0f, unobstructed.lift());
        assertEquals(0f, unobstructed.sideways());
        assertEquals(GdxCardDealMotion.TOUCHDOWN, unobstructed.touchdown());

        var tall = new GdxCardDealMotion.Pile(0f, 0f, 45f, 275f);
        var late = new GdxCardDealMotion.Pile(378f, 75f, 44f, 32f);
        var piles = List.of(tall, late);
        var route = GdxCardDealMotion.plan(from, to, BOARD_CARD, BOARD_CARD * ASPECT,
                -18f, 0f, REST, piles, bounds);
        assertNotEquals(0f, route.sideways(), "A tall column offers an open lane around it");
        checkSweep(from, to, BOARD_CARD, -18f, 0f, route, false, piles, "tall and late columns");
        var aligning = new Vector3();
        GdxCardDealMotion.sample(aligning, from, to, GdxCardDealMotion.TOUCHDOWN - .001f, BOARD_CARD, route);
        assertEquals(0f, aligning.z, .01f, "The detour should merge with a straight tangent");
        for (int step = 0; step <= 16; step++) {
            float p = GdxCardDealMotion.TOUCHDOWN + (1f - GdxCardDealMotion.TOUCHDOWN) * step / 16f;
            GdxCardDealMotion.sample(aligning, from, to, p, BOARD_CARD, route);
            assertEquals(0f, aligning.z, .001f, "The card should slide straight after contact");
        }

        var narrow = new GdxCardDealMotion.Bounds(-850f, 850f, -20f, 20f);
        var arc = GdxCardDealMotion.plan(from, to, BOARD_CARD, BOARD_CARD * ASPECT,
                -18f, 0f, REST, piles, narrow);
        assertEquals(0f, arc.sideways());
        assertTrue(arc.lift() > 0f);
        checkSweep(from, to, BOARD_CARD, -18f, 0f, arc, false, piles, "late landing over tall columns");
        var nearTouchdown = new Vector3();
        GdxCardDealMotion.sample(nearTouchdown, from, to, arc.touchdown() - .001f, BOARD_CARD, arc);
        assertEquals(to.y, nearTouchdown.y, .01f, "Touchdown eases down to the felt");
    }

    @Test
    void communityReachesTheFeltBeforeItsSlotWithATangentAndAFlatSlide() {
        Vector3 from = new Vector3(-540f, 8f, -120f);
        Vector3 to = new Vector3(390f, 0f, 0f);
        var bounds = new GdxCardDealMotion.Bounds(-900f, 900f, -500f, 500f);
        var route = GdxCardDealMotion.planCommunity(from, to, BOARD_CARD, BOARD_CARD * ASPECT,
                -18f, 0f, REST, List.of(), bounds);
        assertEquals(.82f, route.touchdown(), .001f);
        assertTrue(route.directCommunity());
        var before = new Vector3();
        var contact = new Vector3();
        var after = new Vector3();
        GdxCardDealMotion.sample(before, from, to, route.touchdown() - .001f, BOARD_CARD, route);
        GdxCardDealMotion.sample(contact, from, to, route.touchdown(), BOARD_CARD, route);
        GdxCardDealMotion.sample(after, from, to, route.touchdown() + .001f, BOARD_CARD, route);
        assertTrue(contact.dst(to) >= BOARD_CARD * .28f && contact.dst(to) < BOARD_CARD * .5f);
        assertEquals(0f, contact.y, .001f);
        assertEquals(0f, after.y, .001f);
        assertEquals(0f, GdxCardDealMotion.angle(-18f, 0f, route.touchdown(), route), .001f);
        assertTrue(contact.cpy().sub(before).epsilonEquals(after.cpy().sub(contact), .01f));
        float lastHeight = from.y;
        for (int step = 0; step <= 100; step++) {
            GdxCardDealMotion.sample(after, from, to, step / 100f, BOARD_CARD, route);
            float t = (after.x - from.x) / (to.x - from.x);
            assertEquals(from.z + (to.z - from.z) * t, after.z, .001f);
            assertTrue(after.y <= lastHeight, "An unobstructed card should descend throughout the throw");
            lastHeight = after.y;
        }
        assertTrue(after.epsilonEquals(to, .001f));
    }

    @Test
    void communityCanGlideAcrossTheFootprintOfAPreviouslyDealtCard() {
        var from = new Vector3(-500f, 8f, 0f);
        var to = new Vector3(500f, 0f, 0f);
        var bounds = new GdxCardDealMotion.Bounds(-900f, 900f, -500f, 500f);
        var route = GdxCardDealMotion.planCommunity(from, to, BOARD_CARD, BOARD_CARD * ASPECT,
                -18f, 0f, REST, List.of(), bounds);
        var pose = new Vector3();
        GdxCardDealMotion.sample(pose, from, to, route.touchdown(), BOARD_CARD, route);
        float previousCardCenter = to.x - BOARD_CARD - 18f;
        assertTrue(pose.x - previousCardCenter < BOARD_CARD, "The flat slide can start over a dealt card");
        assertEquals(0f, pose.y, .001f);
        assertTrue(pose.x < to.x);
        GdxCardDealMotion.sample(pose, from, to, 1f, BOARD_CARD, route);
        assertTrue(pose.epsilonEquals(to, .001f));
    }

    @Test
    void communityDescendsWhileAdvancingImmediatelyAfterClearingAnOrdinaryPile() {
        Vector3 from = new Vector3(-500f, 8f, 0f);
        Vector3 to = new Vector3(500f, 0f, 0f);
        var bounds = new GdxCardDealMotion.Bounds(-900f, 900f, -500f, 500f);
        var piles = List.of(new GdxCardDealMotion.Pile(0f, 0f, 35f, 36f));
        var route = GdxCardDealMotion.planCommunity(from, to, BOARD_CARD, BOARD_CARD * ASPECT,
                -18f, 0f, REST, piles, bounds);
        assertTrue(route.directCommunity());
        assertTrue(route.lift() > 0f && route.descendFrom() < .66f);
        var before = new Vector3();
        var after = new Vector3();
        GdxCardDealMotion.sample(before, from, to, route.descendFrom(), BOARD_CARD, route);
        GdxCardDealMotion.sample(after, from, to, (route.descendFrom() + route.touchdown()) / 2f,
                BOARD_CARD, route);
        assertTrue(after.y < before.y && after.x > before.x);
        checkSweep(from, to, BOARD_CARD, -18f, 0f, route, true, piles, "ordinary pile in the direct path");
    }

    @Test
    void communityLandingReservesSeveralRenderedFramesForTheSameCheckedTrajectory() {
        var route = new GdxCardDealMotion.Route(0f, 72f, .35f, .88f, .975f, true);
        for (float duration : new float[]{.26f, .52f}) {
            float start = 0f, contact = 0f, previous = 0f;
            for (int frame = 1; frame <= 1000; frame++) {
                float time = frame / 1000f;
                float progress = GdxCardDealMotion.communityProgress(time, duration, BOARD_CARD, route);
                assertTrue(progress >= previous && progress <= 1f);
                if (previous < route.descendFrom() && progress >= route.descendFrom()) start = time;
                if (previous < route.touchdown() && progress >= route.touchdown()) contact = time;
                previous = progress;
            }
            assertEquals(1f, previous);
            assertTrue((contact - start) * duration >= .085f,
                    "The descent should get at least five frames at 60 FPS");
        }
    }

    @Test
    void blockedCommunityFlightTouchesDownAwayFromItsSlotAndSlidesAlongTheRow() {
        var from = new Vector3(-500f, 8f, 0f);
        var to = new Vector3(500f, 0f, 0f);
        var bounds = new GdxCardDealMotion.Bounds(-900f, 900f, -500f, 500f);
        var piles = List.of(new GdxCardDealMotion.Pile(385f, 0f, 25f, 145f),
                new GdxCardDealMotion.Pile(500f, 120f, 16f, 145f),
                new GdxCardDealMotion.Pile(500f, -120f, 16f, 145f));
        var route = GdxCardDealMotion.planCommunity(from, to, BOARD_CARD, BOARD_CARD * ASPECT,
                -18f, 0f, REST, piles, bounds);
        assertFalse(route.directCommunity());
        assertTrue(route.approachesAtFeltHeight());
        assertTrue(route.lift() > BOARD_CARD * .7f);
        checkSweep(from, to, BOARD_CARD, -18f, 0f, route, true, piles, "tall pile before the slot");

        var descending = new Vector3();
        var earlier = new Vector3();
        var contact = new Vector3();
        var sliding = new Vector3();
        float touchdown = route.touchdown();
        GdxCardDealMotion.sample(earlier, from, to, (route.descendFrom() + touchdown) * .5f, BOARD_CARD, route);
        GdxCardDealMotion.sample(descending, from, to, touchdown - .001f, BOARD_CARD, route);
        GdxCardDealMotion.sample(contact, from, to, touchdown, BOARD_CARD, route);
        GdxCardDealMotion.sample(sliding, from, to, touchdown + .001f, BOARD_CARD, route);
        assertTrue(earlier.y > descending.y);
        assertTrue(contact.dst(to) >= BOARD_CARD * .4f);
        assertEquals(to.z, contact.z, .001f);
        assertEquals(to.y, contact.y, .001f);
        assertTrue(contact.cpy().sub(descending).epsilonEquals(sliding.cpy().sub(contact), .03f),
                "The descent meets the slide without changing direction or speed");
        float previousDistance = contact.dst(to);
        for (int frame = 1; frame <= 30; frame++) {
            float progress = touchdown + (1f - touchdown) * frame / 30f;
            GdxCardDealMotion.sample(sliding, from, to, progress, BOARD_CARD, route);
            assertEquals(to.z, sliding.z, .001f);
            assertEquals(to.y, sliding.y, .001f);
            assertTrue(sliding.dst(to) < previousDistance);
            previousDistance = sliding.dst(to);
        }
        assertTrue(sliding.epsilonEquals(to, .001f));
    }

    private static void verify(GdxPerspectiveTable table, float x, float y, Vector3 target,
            float width, int slot, float restAngle, boolean community, List<GdxCardDealMotion.Pile> piles, String caseName) {
        Vector3 from = new Vector3();
        table.dealOrigin(from, x, y, width);
        float startAngle = (slot & 1) == 0 ? -18f : 18f;
        float rear = CAMERA_CENTER - table.boardAt(WIDTH * .5f, HEIGHT * .89f).y + width * ASPECT * .5f;
        float front = CAMERA_CENTER - table.boardAt(WIDTH * .5f, HEIGHT * .10f).y - width * ASPECT * .5f;
        var bounds = new GdxCardDealMotion.Bounds(
                Math.min(from.x, -WIDTH * .5f + width * .5f),
                Math.max(from.x, WIDTH * .5f - width * .5f),
                Math.min(rear, from.z), Math.max(front, from.z));
        var route = community
                ? GdxCardDealMotion.planCommunity(from, target, width, width * ASPECT,
                        startAngle, restAngle, REST, piles, bounds)
                : GdxCardDealMotion.plan(from, target, width, width * ASPECT,
                        startAngle, restAngle, REST, piles, bounds);
        if (community) {
            assertTrue(route.approachesAtFeltHeight(), caseName + " needs a clear slide: " + route);
        }
        checkSweep(from, target, width, startAngle, restAngle, route, community, piles, caseName);
    }

    private static void checkSweep(Vector3 from, Vector3 to, float width, float startAngle,
            float endAngle, GdxCardDealMotion.Route route, boolean community, List<GdxCardDealMotion.Pile> piles,
            String caseName) {
        Vector3 position = new Vector3();
        for (int frame = 0; frame <= 1_000; frame++) {
            float progress = frame / 1000f;
            GdxCardDealMotion.sample(position, from, to, progress, width, route, community);
            assertTrue(Float.isFinite(position.y), caseName);
            double radians = Math.toRadians(GdxCardDealMotion.angle(startAngle, endAngle, progress, route));
            double c = Math.cos(radians), s = Math.sin(radians);
            for (var pile : piles) {
                if (position.y + REST >= pile.top() - .01f) continue;
                float x = pile.x() - position.x, z = pile.z() - position.z;
                double u = Math.max(0d, Math.abs(x * c + z * s) - width * .5f);
                double v = Math.max(0d, Math.abs(z * c - x * s) - width * ASPECT * .5f);
                if (Math.hypot(u, v) < pile.radius()) {
                    fail(caseName + " intersects " + pile + " at " + progress + " " + position + " " + route);
                }
            }
        }
        assertTrue(position.epsilonEquals(to, .001f), caseName);
    }

    private static List<GdxCardDealMotion.Pile> racks(float handZ, int layout) {
        var piles = new ArrayList<GdxCardDealMotion.Pile>();
        float potZ = -BOARD_CARD * ASPECT * .50f - 69f;
        int[] counts = RACK_HEIGHTS[layout];
        for (int slot = 0; slot < counts.length; slot++) {
            addPile(piles, GdxTableChipSlots.offsetX(slot, DIAMETER, 165f, 24f),
                    potZ - GdxTableChipSlots.offsetY(slot, DIAMETER, 45f, 24f), counts[slot]);
        }
        float bank = CoronaPokerGdxTable.localChipBankOffset(BOARD_CARD);
        for (int slot = 0; slot < GdxTableChipSlots.LOCAL_SLOT_COUNT; slot++) {
            float x = GdxTableChipRack.localX(slot, DIAMETER, bank);
            float z = handZ + BOARD_CARD * .46f - GdxTableChipRack.localOffsetY(slot, DIAMETER, HEIGHT);
            int count = GdxTableChipRack.localLeft(slot) || layout >= 2 ? counts[(slot + 1) % counts.length] : 0;
            addPile(piles, x, z, count);
        }
        return piles;
    }

    private static void addPile(List<GdxCardDealMotion.Pile> piles, float x, float z, int count) {
        if (count > 0) {
            piles.add(new GdxCardDealMotion.Pile(x, z, .59f * DIAMETER,
                    count * GdxTableChipRack.thickness(DIAMETER) + .1f));
        }
    }
}
