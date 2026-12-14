/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GdxChipMotionTest {
    private static final float D = 39f, H = GdxTableChipRack.thickness(D);
    private static final long SECOND = 1_000_000_000L;

    @Test void splitArrivalsKeepBothPilesWhenTheNextBetOrWithdrawalChangesTheirSize() {
        var rack = GdxTableChipSlots.pot();
        rack.arrangePot(new int[]{0, 0, 0, 5}, new int[4]);
        int first = rack.slot(3, 0), second = rack.slot(3, 1);
        assertNotEquals(first, second);
        assertEquals(3, rack.height(3, 0, 5));
        assertEquals(2, rack.height(3, 1, 5));
        for (int count : new int[]{5, 6, 11, 20, 23, 91, 24, 10, 4, 2, 1, 0}) {
            int[] amounts = {2, 4, 3, count};
            rack.arrangePot(amounts, amounts);
            if (count > 1) {
                assertEquals(first, rack.slot(3, 0));
                assertEquals(second, rack.slot(3, 1));
            }
            int[] heights = new int[rack.piles(3)];
            for (int i = 0; i < count; i++) {
                int pile = rack.pileForChip(3, i);
                assertEquals(heights[pile]++, rack.levelForChip(3, i));
            }
            for (int pile = 0; pile < heights.length; pile++) {
                assertEquals(heights[pile], rack.height(3, pile, count));
            }
        }
        assertEquals(0, rack.piles(3));
    }

    @Test void touchingDownPastCentreContinuesOnTheSameLayerAndSettlesInRealTime() {
        var from = new GdxTableChipFlight.Contact(-6 * D, -3 * D, 0, .4f);
        var to = new GdxTableChipFlight.Contact(0, 0, H * 3, .7f);
        var arc = new GdxTableChipFlight.Arc();
        arc.prepare(from, to, 800, 600, D, List.of(), 3, 5123, SECOND, .7f, List.of());
        var pose = new GdxTableChipFlight.Pose();
        GdxTableChipFlight.sampleParabola(pose, from, to, 1f, D, List.of(), 0, 5123, arc);
        assertEquals(to.height(), pose.height);
        assertFalse(pose.tumbling);
        assertTrue(pose.x > D * .09f && pose.x < D * .17f);
        assertEquals(pose.x * .5f, pose.y, .0001f);
        var rack = new GdxTableChipRack.Impact();
        rack.land(3, SECOND, SECOND, arc.slideX(), arc.slideY());
        assertEquals(pose.x, rack.offsetX(3, D));
        assertEquals(pose.y, rack.offsetY(3, D, .1f));
        assertEquals(0, rack.offsetX(2, D));
        rack.advance(SECOND + 15_000_000L);
        assertTrue(rack.offsetX(3, D) > pose.x);
        rack.land(4, SECOND + 50_000_000L, SECOND + 50_000_000L, 0, .1f);
        rack.advance(SECOND + 100_000_000L);
        float returning = rack.offsetX(3, D);
        assertTrue(returning < 0 && returning > -.25f * pose.x);
        assertTrue(rack.offsetY(4, D) > 0);
        // Missing the first displayed frames cannot stretch the spring.
        var late = new GdxTableChipRack.Impact();
        late.land(3, SECOND, SECOND + 100_000_000L, arc.slideX(), arc.slideY());
        assertEquals(returning, late.offsetX(3, D));
        rack.advance(SECOND + 240_000_000L);
        assertFalse(rack.moving());
        assertEquals(0, rack.offsetX(3, D));
        assertEquals(0, rack.offsetY(4, D));
    }

    @Test void aPreviousImpactCannotPullAnIncomingChipOffItsPlannedLanding() {
        var from = new GdxTableChipFlight.Contact(-6 * D, -3 * D, 0, .4f);
        var to = new GdxTableChipFlight.Contact(0, 0, H * 3, .7f);
        var arc = new GdxTableChipFlight.Arc();
        arc.prepare(from, to, 800, 600, D, List.of(), 3, 5123, SECOND, .7f, List.of());
        for (float depth : new float[]{1f, .1f}) {
            var rack = new GdxTableChipRack.Impact();
            rack.kick(SECOND - 18_000_000L, 1234);
            rack.advance(SECOND);
            assertNotEquals(0f, rack.offsetX(3, D));
            arc.land(rack, 3, SECOND, SECOND, depth);
            assertEquals(arc.slideX() * D, rack.offsetX(3, D), .00001f);
            assertEquals(arc.slideY() * D, rack.offsetY(3, D, depth), .00001f);
        }
    }

    @Test void reserveRimClearanceAndDoNotSlideTheFirstChipOnTheFelt() {
        var from = new GdxTableChipFlight.Contact(-7 * D, 0, H, 0);
        var arc = new GdxTableChipFlight.Arc();
        for (float height : new float[]{0f, H}) {
            var to = new GdxTableChipFlight.Contact(0, 0, height, 0);
            var neighbour = new GdxTableChipFlight.Pile(D * 1.15f, 0, H * 6, 2);
            arc.prepare(from, to, 800, 600, D, List.of(neighbour), 1, 5123, SECOND, .7f, List.of());
            assertTrue(arc.slideX() >= 0f && arc.slideX() < .02f);
            if (height == 0) assertEquals(0f, arc.slideX());
        }
    }

    @Test void liftingAwayFromATightRowDoesNotLaunchTheChipOffScreen() {
        var from = new GdxTableChipFlight.Contact(0, 0, 0, 0);
        var to = new GdxTableChipFlight.Contact(0, 6 * D, H, 0);
        var neighbour = new GdxTableChipFlight.Pile(0, -1.01f * D, H * 10, 2);
        var arc = new GdxTableChipFlight.Arc();
        var pose = new GdxTableChipFlight.Pose();
        arc.prepare(from, to, 800, 600, D, List.of(neighbour), 1, 5, SECOND, .5f, List.of());
        GdxTableChipFlight.sampleParabola(pose, from, to, .5f, D, List.of(), 0f, 5, arc);
        assertTrue(pose.height < 2 * D);
    }

    @Test void aRemoteThrowBendsInwardInsteadOfClippingTheTopEdge() {
        var from = new GdxTableChipFlight.Contact(0, 545, 0, 0);
        var to = new GdxTableChipFlight.Contact(9 * D, 545, 0, 0);
        var screen = new Vector3();
        var arc = new GdxTableChipFlight.Arc((x, y, height) -> screen.set(x, y + height, 0));
        arc.prepare(from, to, 800, 600, D, List.of(), 3, 5, SECOND, .5f, List.of());
        var pose = new GdxTableChipFlight.Pose();
        for (int i = 0; i <= 60; i++) {
            GdxTableChipFlight.sampleParabola(pose, from, to, i / 60f, D, List.of(), 0, 5, arc);
            assertTrue(pose.y + pose.height + .5f * D <= 600);
        }
    }

    @Test void anOpenThrowFlipsOnceAndFollowsAParabolaAtConstantForwardSpeed() {
        var from = new GdxTableChipFlight.Contact(-4 * D, 3 * D, 6 * H, 0f);
        var to = new GdxTableChipFlight.Contact(4 * D, -3 * D, 0f, .3f);
        var pose = new GdxTableChipFlight.Pose();
        var arc = new GdxTableChipFlight.Arc();
        for (int chip = 0; chip < 16; chip++) {
            long seed = GdxTableChipFlight.tossSeed(SECOND, chip, 2);
            arc.prepare(from, to, 800, 600, D, List.of(), 3, seed, SECOND, .45f, List.of());
            GdxTableChipFlight.sampleParabola(pose, from, to, .5f, D, List.of(), 0, seed, arc);
            float rise = pose.height - .5f * from.height();
            assertTrue(rise > D && rise < 2 * D);
            float sign = Math.signum(pose.tumbleAngle);
            float previousAngle = 0;
            for (int frame = 1; frame < 120; frame++) {
                float t = frame / 120f;
                GdxTableChipFlight.sampleParabola(pose, from, to, t, D, List.of(), 0, seed, arc);
                assertEquals(from.x() + (to.x() - from.x()) * t, pose.x, .0001f);
                assertEquals(from.y() + (to.y() - from.y()) * t, pose.y, .0001f);
                assertEquals((1 - t) * (from.height() + 4 * rise * t), pose.height, .0001f);
                assertTrue(sign * pose.tumbleAngle > previousAngle);
                previousAngle = sign * pose.tumbleAngle;
            }
            assertEquals(2 * Math.PI, previousAngle, .02);
        }
    }

    @Test void crossingTheNextRowInEitherDirectionNeverNeedsAnOversizedLob() {
        var near = new GdxTableChipFlight.Contact(0, 0, 0, 0);
        var far = new GdxTableChipFlight.Contact(0, 8 * D, 0, 0);
        var pile = new GdxTableChipFlight.Pile(0, 1.01f * D, 10 * H, 3);
        var arc = new GdxTableChipFlight.Arc();
        var pose = new GdxTableChipFlight.Pose();
        for (boolean inbound : new boolean[]{true, false}) {
            var from = inbound ? far : near;
            var to = inbound ? near : far;
            arc.prepare(from, to, 800, 600, D, List.of(pile), 4, 87, SECOND, .415f, List.of());
            var scene = new GdxChipContacts();
            var track = new GdxChipContacts.Track();
            for (int i = 0; i <= 100; i++) {
                scene.begin(D, SECOND + i * 4_150_000L);
                for (int j = 0; j < 10; j++) scene.standing(j, pile.x(), pile.y(), j * H);
                float t = i / 100f;
                GdxTableChipFlight.sampleParabola(pose, from, to, t, D, List.of(pile), 0, 87, arc);
                assertTrue(pose.height < 3 * D);
                float x = pose.x, y = pose.y, height = pose.height;
                scene.place(pose, track, t, 4, from, to);
                assertEquals(x, pose.x, .001f);
                assertEquals(y, pose.y, .001f);
                assertEquals(height, pose.height, .001f);
            }
        }
    }

    @Test void descendingTowardsTheViewerDoesNotReverseOnScreen() {
        var screen = new Vector3();
        var arc = new GdxTableChipFlight.Arc((x, y, z) -> screen.set(x, y + 1.25f * z, 0));
        var from = new GdxTableChipFlight.Contact(4 * D, 10 * D, H, 0);
        var to = new GdxTableChipFlight.Contact(4 * D, 2 * D, 3 * H, 0);
        var pose = new GdxTableChipFlight.Pose();
        arc.prepare(from, to, 800, 600, D, List.of(), 1, 21, SECOND, .5f, List.of());
        float last = Float.POSITIVE_INFINITY;
        for (int i = 0; i <= 120; i++) {
            GdxTableChipFlight.sampleParabola(pose, from, to, i / 120f, D, List.of(), 0, 21, arc);
            float y = pose.y + 1.25f * pose.height;
            assertTrue(y < last);
            last = y;
        }
    }

    @Test void fastThrowsGetMoreAirtimeWithoutSlowingAnOrdinaryBetOrStretchingAnAllIn() {
        var ordinary = GdxTableChipFlight.Stream.plan(1, .92f);
        assertEquals(.92f, ordinary.duration());
        assertTrue(GdxTableChipFlight.Stream.plan(1, .34f).duration() > .34f);
        var allIn = GdxTableChipFlight.Stream.plan(54, 2f);
        assertEquals(1, allIn.burst());
        assertTrue(allIn.duration() > .40f && allIn.duration() < .45f);
        assertEquals(2f, allIn.launch(53) + allIn.duration(), .00001f);
        for (int i = 1; i < 54; i++) assertTrue(allIn.launch(i) > allIn.launch(i - 1));
    }

    @Test void aHundredChipPayoutKeepsAdvancingAfterSolidContactsAtDifferentFrameRates() {
        for (int fps : new int[]{24, 60, 120, 240}) verifyStream(fps);
    }

    private static void verifyStream(int fps) {
        int count = 100;
        var stream = CoronaPokerGdxTable.payoutStream(count, true);
        var arcs = new GdxTableChipFlight.Arc[count];
        var tracks = new GdxChipContacts.Track[count];
        var scene = new GdxChipContacts();
        var pose = new GdxTableChipFlight.Pose();
        var traffic = new ArrayList<GdxTableChipFlight.Arc>();
        float[] previous = new float[count];
        int peak = 0;
        for (int frame = 0; frame < 2 * fps; frame++) {
            float now = frame / (float) fps;
            scene.begin(D, SECOND + frame * SECOND / fps);
            traffic.clear();
            for (int i = 0; i < count; i++) {
                float t = (now - stream.launch(i)) / stream.duration();
                if (t <= 0f || t >= 1f) continue;
                int layer = i % stream.burst();
                int pile = i / 10;
                var from = new GdxTableChipFlight.Contact(0, 0, layer * H, 0);
                var to = new GdxTableChipFlight.Contact(7 * D, (pile - 5) * 1.15f * D, i % 10 * H, .5f);
                long seed = GdxTableChipFlight.tossSeed(1755555L, i, 2);
                if (arcs[i] == null) {
                    tracks[i] = new GdxChipContacts.Track();
                    arcs[i] = new GdxTableChipFlight.Arc();
                    arcs[i].prepare(from, to, 800, 600, D, List.of(), pile, seed,
                            (long) (stream.launch(i) * SECOND), stream.duration(), traffic);
                }
                traffic.add(arcs[i]);
                GdxTableChipFlight.sampleParabola(pose, from, to, t, D, List.of(), 0, seed, arcs[i]);
                if (Math.abs(t - .5f) <= .06f) {
                    assertTrue(Math.cos(pose.tumbleAngle) < 0, "A dense stream lost its end-over-end flip");
                }
                float length = Vector2.len(to.x(), to.y());
                float expected = Vector2.dot(to.x(), to.y(), pose.x, pose.y) / length;
                scene.place(pose, tracks[i], t, pile, from, to);
                float forward = Vector2.dot(to.x(), to.y(), pose.x, pose.y) / length;
                assertEquals(expected, forward, .002f);
                assertTrue(forward > previous[i], "An airborne chip stopped or reversed");
                previous[i] = forward;
            }
            peak = Math.max(peak, traffic.size());
        }
        assertTrue(peak > 15 && peak < 40);
        for (float travelled : previous) assertTrue(travelled > 6f * D);
    }

    @Test void remotePayoutIsEvenlySpacedAndKeepsSpeedThroughContact() {
        int count = 100;
        var flat = CoronaPokerGdxTable.payoutStream(count, false);
        var local = CoronaPokerGdxTable.payoutStream(count, true);
        assertTrue(flat.duration() < .8f);
        assertTrue(flat.launch(count - 1) + flat.duration() < local.launch(count - 1) + local.duration());
        for (int i = 1; i < count; i++) {
            assertEquals(flat.gap(), flat.launch(i) - flat.launch(i - 1), .00001f);
        }
        var control = new Vector2();
        for (float x : new float[]{-800f, 800f}) {
            GdxTableChipFlight.screenControl(control, 0, 0, x, 0, -210, 330);
            assertTrue(2 * (1 - control.x / x) > .8f);
            assertTrue(2 * control.x / x > .8f);
        }
    }
}
