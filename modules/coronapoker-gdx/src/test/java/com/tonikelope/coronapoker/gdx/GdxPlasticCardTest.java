/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.math.Vector3;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class GdxPlasticCardTest {
    @Test void theWholeCardStartsAndFinishesFlatAtItsOriginalFootprint() {
        Vector3 point = new Vector3();
        var shape = new GdxPlasticCard.CommunityTurn();
        for (float direction : new float[]{-1f, 1f}) {
            for (float progress : new float[]{0f, 1f}) {
                shape.set(100f, 140f, progress, direction, GdxPlasticCard.STANDARD);
                for (int row = 0; row <= 16; row++) {
                    for (int column = 0; column <= 28; column++) {
                        float u = column / 28f;
                        float v = row / 16f;
                        shape.sample(point, u, v);
                        assertEquals((u - 0.5f) * 100f * (progress == 0f ? 1 : -1), point.x, 0.0001f);
                        assertEquals(0f, point.y, 0.0001f);
                        assertEquals((v - 0.5f) * 140f, point.z, 0.0001f);
                    }
                }
            }
        }
    }

    @Test void pairTurnsInLayerOrderWithoutPausingOrOvershooting() {
        for (int layer = 0; layer < 2; layer++) {
            float last = GdxPlasticCard.pairTurn(0f, layer);
            assertEquals(0f, last);
            for (int frame = 1; frame <= 240; frame++) {
                float p = frame / 240f;
                float turn = GdxPlasticCard.pairTurn(p, layer);
                assertTrue(turn > last && turn <= 1f);
                assertTrue(Math.abs(turn - p) < .04f);
                last = turn;
            }
            assertEquals(1f, last);
        }
        assertTrue(GdxPlasticCard.pairTurn(.5f, 0) < .5f);
        assertTrue(GdxPlasticCard.pairTurn(.5f, 1) > .5f);
    }

    @Test void lightFollowsBothSidesOfTheBendThroughEdgeOnAndRelease() {
        var shape = new GdxPlasticCard.CommunityTurn();
        var normal = new Vector3();
        var point = new Vector3();
        var across = new Vector3();
        var along = new Vector3();
        for (int direction : new int[]{-1, 1}) {
            for (int frame = 0; frame <= 80; frame++) {
                shape.set(124f, 172f, frame / 80f, direction, GdxPlasticCard.motion(42));
                for (int i = 1; i < 20; i++) {
                    float u = i * .05f;
                    shape.sample(point, normal, u, .4f);
                    shape.sample(across, u + .005f, .4f);
                    shape.sample(point, u - .005f, .4f);
                    across.sub(point);
                    shape.sample(along, u, .405f);
                    shape.sample(point, u, .395f);
                    along.sub(point);
                    assertEquals(1f, normal.len(), .00001f);
                    assertTrue(along.crs(across).nor().dot(normal) > .9999f);
                }
            }
        }
    }

    @Test void aLightPeekLiftsOnlyTheNearPartBeforeTheBendTravelsInward() {
        var peek = new GdxPlasticCard.PeekShape();
        var point = new Vector3();
        peek.set(.15f);
        peek.sample(point, 100f, 140f, .5f, .35f);
        assertEquals(0f, point.y);
        peek.sample(point, 100f, 140f, .5f, 1f);
        assertTrue(point.y > 1f);
        peek.set(.85f);
        peek.sample(point, 100f, 140f, .5f, .35f);
        assertTrue(point.y > 1f);
    }

    @Test void communityTurnKeepsBothDimensionsAndContactsTheFelt() {
        var shape = new GdxPlasticCard.CommunityTurn();
        var point = new Vector3();
        var previous = new Vector3();
        for (long seed : new long[]{0, 11, 12, 105}) {
            var motion = GdxPlasticCard.motion(seed);
            for (float direction : new float[]{-1f, 1f}) {
                for (int frame = 0; frame <= 60; frame++) {
                    shape.set(100f, 140f, frame / 60f, direction, motion);
                    float minimumHeight = Float.POSITIVE_INFINITY;
                    for (boolean acrossWidth : new boolean[]{true, false}) {
                        for (float fixed : new float[]{0f, 0.5f, 1f}) {
                            float length = 0f;
                            for (int step = 0; step <= 100; step++) {
                                float distance = step / 100f;
                                shape.sample(point, acrossWidth ? distance : fixed,
                                        acrossWidth ? fixed : distance);
                                assertTrue(Float.isFinite(point.x) && Float.isFinite(point.z));
                                assertTrue(point.y >= -0.0001f, "Community card penetrates the felt");
                                minimumHeight = Math.min(minimumHeight, point.y);
                                if (step > 0) length += point.dst(previous);
                                previous.set(point);
                            }
                            assertEquals(acrossWidth ? 100f : 140f, length, 0.005f);
                        }
                    }
                    assertEquals(0f, minimumHeight, 0.001f, "The card loses contact with the felt");
                }
            }
        }
    }

    @Test void communityTurnFlexesAtTheGripFirstAndSettlesFlat() {
        var shape = new GdxPlasticCard.CommunityTurn();
        var left = new Vector3();
        var right = new Vector3();
        for (float direction : new float[]{-1f, 1f}) {
            float support = direction > 0f ? 1f : 0f;
            shape.set(100f, 140f, 0.22f, direction, GdxPlasticCard.STANDARD);
            assertEquals(0f, bow(shape, support, 0.5f), 0.005f);
            assertTrue(bow(shape, 0.5f, 1f - support) > 2.4f);
            shape.sample(left, 0.5f, 0f);
            shape.sample(right, 0.5f, 1f);
            assertTrue(right.y - left.y > 1f && right.y - left.y < 3f);

            shape.set(100f, 140f, 0.53f, direction, GdxPlasticCard.STANDARD);
            float bowMidTurn = bow(shape, 0f, 1f);
            assertTrue(bowMidTurn > 4.8f && bowMidTurn < 7.3f);
            assertTrue(bow(shape, support, 0.5f) > 0.25f, "The bend has not spread across the card");
            shape.set(100f, 140f, 0.78f, direction, GdxPlasticCard.STANDARD);
            assertTrue(bow(shape, 0f, 1f) < 1f);
            shape.set(100f, 140f, 0.94f, direction, GdxPlasticCard.STANDARD);
            assertEquals(0f, bow(shape, 0f, 1f), 0.001f);
            for (float progress : new float[]{0f, 0.9999f, 1f}) {
                shape.set(100f, 140f, progress, direction, GdxPlasticCard.STANDARD);
                shape.sample(right, 1f, 1f);
                assertEquals(progress == 0f ? 50f : -50f, right.x, 0.0001f);
                assertEquals(0f, right.y, 0.0001f);
                assertEquals(70f, right.z, 0.0001f);
            }
        }
    }

    @Test void communityTurnVariesWithTheGestureSeedAndRepeatsWithinAReveal() {
        var shape = new GdxPlasticCard.CommunityTurn();
        var first = new Vector3();
        var second = new Vector3();
        shape.set(100f, 140f, 0.36f, 1f, GdxPlasticCard.motion(12));
        shape.sample(first, 0.05f, 0.95f);
        shape.set(100f, 140f, 0.36f, 1f, GdxPlasticCard.motion(11));
        shape.sample(second, 0.05f, 0.95f);
        assertTrue(first.dst(second) > 0.1f && first.dst(second) < 8f);
        shape.set(100f, 140f, 0.36f, 1f, GdxPlasticCard.motion(12));
        shape.sample(second, 0.05f, 0.95f);
        assertEquals(first, second);
    }

    private static float bow(GdxPlasticCard.CommunityTurn shape, float from, float to) {
        var left = new Vector3();
        var middle = new Vector3();
        var right = new Vector3();
        shape.sample(left, from, 0.5f);
        shape.sample(middle, (from + to) * 0.5f, 0.5f);
        shape.sample(right, to, 0.5f);
        return middle.dst(left.lerp(right, 0.5f));
    }

    @Test void airborneFlexDoesNotStretchTheCardOrSnapOnLanding() {
        Vector3 current = new Vector3();
        Vector3 previous = new Vector3();
        for (float progress : new float[]{0f, 0.0001f, 0.25f, 0.5f, 0.75f, 0.9999f, 1f}) {
            float length = 0f;
            for (int step = 0; step <= 100; step++) {
                GdxPlasticCard.flight(current, 100f, 140f, 0.5f, step / 100f, progress);
                if (step > 0) length += current.dst(previous);
                previous.set(current);
            }
            assertEquals(140f, length, 0.002f);
        }
        GdxPlasticCard.flight(current, 100f, 140f, 1f, 1f, 0.9999f);
        GdxPlasticCard.flight(previous, 100f, 140f, 1f, 1f, 1f);
        assertTrue(current.dst(previous) < 0.01f);
        assertEquals(.32f, GdxPlasticCard.thickness(63f), .0001f);
    }

    @Test void theFinalHandoffDoesNotPopOrBounce() {
        Vector3 previous = new Vector3();
        Vector3 settled = new Vector3();
        var shape = new GdxPlasticCard.CommunityTurn();
        for (float direction : new float[]{-1f, 1f}) {
            for (float u : new float[]{0f, 0.5f, 1f}) {
                for (float v : new float[]{0f, 1f}) {
                    shape.set(100f, 140f, 0.9999f, direction, GdxPlasticCard.STANDARD);
                    shape.sample(previous, u, v);
                    shape.set(100f, 140f, 1f, direction, GdxPlasticCard.STANDARD);
                    shape.sample(settled, u, v);
                    assertTrue(previous.dst(settled) < 0.02f);
                }
            }
        }
    }
    @Test void cornerLiftPreservesBothDimensionsAndKeepsASupportedRegion() {
        var shape = new GdxPlasticCard.PeekShape();
        Vector3 point = new Vector3();
        Vector3 previous = new Vector3();
        for (float amount : new float[]{0f, 0.001f, 0.1f, 0.3f, 0.6f, 1f}) {
            shape.set(amount);
            int supported = 0;
            for (int row = 0; row <= 10; row++) {
                float length = 0f;
                for (int column = 0; column <= 200; column++) {
                    shape.sample(point, 100f, 140f, column / 200f, row / 10f);
                    assertTrue(point.y >= -0.001f, "The sheet penetrates the table");
                    if (point.y < 0.001f) supported++;
                    if (column > 0) length += point.dst(previous);
                    previous.set(point);
                }
                assertEquals(100f, length, 0.05f, "The corner stretches across its width");
            }
            assertTrue(supported > 400, "The resting region has lifted off the table");
            for (int column = 0; column <= 10; column++) {
                float length = 0f;
                for (int row = 0; row <= 200; row++) {
                    shape.sample(point, 100f, 140f, column / 10f, row / 200f);
                    if (row > 0) length += point.dst(previous);
                    previous.set(point);
                }
                assertEquals(140f, length, 0.06f, "The corner stretches along its length");
            }
        }
    }

    @Test void thePeekUsesABroadBendRatherThanAPermanentCrease() {
        var shape = new GdxPlasticCard.PeekShape();
        shape.set(1f);
        var point = new Vector3(); var normal = new Vector3();
        var previous = new Vector3(); var previousNormal = new Vector3();
        float minRadius = Float.POSITIVE_INFINITY;
        for (int step=0; step<=1000; step++) {
            shape.sample(point, normal, 100f, 140f, .1f, step/1000f);
            if (step>0) {
                double angle = Math.atan2(new Vector3(normal).crs(previousNormal).len(), normal.dot(previousNormal));
                if (angle > .0005) minRadius = Math.min(minRadius, (float)(point.dst(previous)/angle));
            }
            previous.set(point); previousNormal.set(normal);
        }
        assertTrue(minRadius > 36f, "A tight crease has returned to the lifted sheet");
    }

    @Test void privateIndexesFaceTheViewerWithoutExposingTheWholeCard() {
        var shape = new GdxPlasticCard.PeekShape();
        shape.set(1f);
        Vector3 at = new Vector3(), du = new Vector3(), dv = new Vector3();
        Vector3 eye = new Vector3(0f, 0.602f, 0.799f);
        for (float v : new float[]{0.72f, 0.90f}) {
            shape.sample(at, 100f, 140f, 0.10f, v);
            shape.sample(du, 100f, 140f, 0.101f, v);
            shape.sample(dv, 100f, 140f, 0.10f, v + 0.001f);
            du.sub(at);
            dv.sub(at).crs(du).nor();
            assertTrue(dv.dot(eye) < -0.60f, "The rank or suit is edge-on to the viewer");
        }
        shape.sample(at, 100f, 140f, 0.5f, 0.1f);
        assertEquals(0f, at.y, 0.001f);
        shape.set(0f);
        shape.sample(at, 100f, 140f, 0.1f, 0.9f);
        assertEquals(new Vector3(-40f, 0f, 56f).x, at.x, 0.001f);
        assertEquals(0f, at.y, 0.001f);
        assertEquals(56f, at.z, 0.001f);
    }

    @Test void aReleasedPeekLandsOnceAtTheSameTimeAcrossFrameRates() {
        for (float lift : new float[]{.15f, .5f, 1f}) {
            float reference = -1f;
            for (int fps : new int[]{20, 30, 60, 120, 240}) {
                var motion = new GdxPlasticCard.PeekMotion();
                motion.drag(lift, 0f);
                float previous = lift;
                for (int frame = 1; frame <= fps; frame++) {
                    motion.update(false, 1f / fps);
                    float now = motion.lift();
                    assertTrue(now >= 0f && now <= previous, "A resting card bounced");
                    if (frame == fps / 10) {
                        if (reference < 0f) reference = now;
                        assertEquals(reference, now, .00001f);
                        assertEquals(.5f, now / lift, .025f);
                        assertTrue(motion.freeEdge() > .75f);
                    }
                    if (frame * 4 == fps) assertTrue(now > 0f && now < .02f);
                    if (frame * 10 >= fps * 3) assertEquals(0f, now);
                    previous = now;
                }
                motion.drag(lift, 0f);
                motion.update(false, .7f);
                assertEquals(0f, motion.lift());
            }
        }
    }

    @Test void aFreeEdgeStraightensBeforeTheBodyWithoutTwistingBackTowardsTheThumb() {
        var shape = new GdxPlasticCard.UncoverShape();
        var motion = new GdxPlasticCard.PeekMotion();
        var point = new Vector3();
        var normal = new Vector3();
        motion.drag(1f, 0f);
        motion.update(false, .1f);
        float lift = motion.lift();
        float[] angle = new float[2], height = new float[2], skew = new float[2];
        for (int i = 0; i < 2; i++) {
            shape.set(lift, 0f, .5f, i == 0 ? 0f : motion.freeEdge());
            shape.samplePacket(point, normal, 100, 140, 0, 70, 0);
            angle[i] = (float) Math.acos(normal.y);
            shape.samplePacket(point, normal, 100, 140, 0, 0, 0);
            height[i] = point.y;
            shape.samplePacket(point, normal, 100, 140, -50, 60, 0);
            float left = point.y;
            shape.samplePacket(point, normal, 100, 140, 50, 60, 0);
            skew[i] = Math.abs(left - point.y);
        }
        assertTrue(angle[1] < .85f * angle[0]);
        assertTrue(height[1] > .95f * height[0] && height[0] > 1f);
        assertTrue(skew[1] < .25f * skew[0]);
    }

    @Test void aRegripContinuesTheBendAndOnlyADownwardDragAddsClosingSpeed() {
        var motion = new GdxPlasticCard.PeekMotion();
        motion.drag(1f, 0f);
        motion.update(false, .1f);
        float lift = motion.lift(), unloaded = motion.freeEdge();
        motion.update(true, .001f);
        assertEquals(lift, motion.lift(), .008f);
        assertEquals(unloaded, motion.freeEdge(), .01f);
        for (int frame = 0; frame < 60; frame++) motion.update(true, 1f / 60f);
        assertEquals(1f, motion.lift());
        assertEquals(0f, motion.freeEdge());
        motion.drag(.5f, .02f);
        motion.update(false, .04f);
        float pushed = motion.lift();
        motion.cover();
        motion.drag(.5f, .02f);
        motion.update(false, .04f);
        assertTrue(pushed < motion.lift() && motion.lift() < .5f);
        motion.cover();
        motion.update(false, .01f);
        assertEquals(0f, motion.lift());
        assertEquals(0f, motion.freeEdge());
    }

    @Test void draggingUsesThePressedThirdAndLeavesButtonRandomnessAlone() {
        var motion = new GdxPlasticCard.PeekMotion(new SplittableRandom(67));
        var button = new GdxPlasticCard.PeekMotion(new SplittableRandom(67));
        for (float x : new float[]{.05f, .29f, .5f, .71f, .98f}) {
            motion.beginDrag(x);
            motion.drag(.4f, .02f);
            float grip = motion.gripSkew();
            assertEquals(x < .33f ? .68f : x > .67f ? -.68f : 0f, grip);
            motion.update(false, .05f);
            assertTrue(motion.lift() > 0f);
            motion.beginDrag(1f - x);
            motion.drag(.6f, .02f);
            assertEquals(grip, motion.gripSkew(), "Catching a moving pair keeps the same grip");
            motion.drag(0f, .02f);
            motion.drag(.4f, .02f);
            assertEquals(grip, motion.gripSkew());
            motion.update(false, .4f);
            motion.update(true, .02f);
            button.update(true, .02f);
            assertEquals(button.gripSkew(), motion.gripSkew());
            assertEquals(button.lift(), motion.lift());
            motion.update(false, .4f);
            button.update(false, .4f);
        }
    }

    @Test void onlyAPressAfterFullRestTakesANewGrip() {
        var motion = new GdxPlasticCard.PeekMotion(new SplittableRandom(67));
        var reference = new GdxPlasticCard.PeekMotion(new SplittableRandom(67));
        motion.update(true, .05f);
        float firstLift = motion.lift(), firstGrip = motion.gripSkew();
        reference.update(true, .05f);
        assertEquals(reference.lift(), firstLift);
        for (int i = 0; i < 100; i++) motion.update(true, .02f);
        assertEquals(1f, motion.lift());
        assertEquals(firstGrip, motion.gripSkew());
        motion.update(false, .23f);
        assertTrue(motion.lift() > 0f && motion.lift() < .1f);
        motion.update(true, .02f);
        assertEquals(firstGrip, motion.gripSkew());
        motion.drag(.3f, .01f);
        motion.drag(0f, .01f);
        motion.drag(.5f, .01f);
        assertEquals(firstGrip, motion.gripSkew(), "The pointer never let go");
        motion.update(false, .4f);
        reference.cover();
        for (int i = 0; i < 20; i++) motion.update(false, .05f);
        assertEquals(0f, motion.lift());
        motion.update(true, .05f);
        reference.update(true, .05f);
        assertNotEquals(firstGrip, motion.gripSkew());
        assertEquals(firstLift, motion.lift());
        assertEquals(reference.gripSkew(), motion.gripSkew());
        assertEquals(reference.lift(), motion.lift());
    }

    @Test void successivePeeksMoveTheContactAcrossTheEdgeOnlyAfterReleaseAndRest() {
        var motion = new GdxPlasticCard.PeekMotion(new SplittableRandom(325));
        int zones = 0;
        float previous = 0f;
        for (int i = 0; i < 100; i++) {
            motion.update(true, .02f);
            float grip = motion.gripSkew();
            assertTrue(Math.abs(grip) <= .8f);
            if (i > 0) assertTrue(Math.abs(previous - grip) >= .43f);
            zones |= grip < -.5f ? 1 : grip > .5f ? 2 : 4;
            motion.drag(.7f, .02f);
            motion.update(false, .15f);
            motion.update(true, .01f);
            assertEquals(grip, motion.gripSkew());
            for (int j = 0; j < 20; j++) motion.update(false, .02f);
            assertEquals(0f, motion.lift());
            previous = grip;
        }
        assertEquals(7, zones);
    }

    @Test void varyingTheGripPreservesTheOriginalLiftAndReleaseAtEveryFrame() {
        var a = new GdxPlasticCard.PeekMotion(new SplittableRandom(21));
        var b = new GdxPlasticCard.PeekMotion(new SplittableRandom(47));
        for (int frame = 1; frame <= 100; frame++) {
            boolean held = frame <= 75;
            a.update(held, 1f / 60f);
            b.update(held, 1f / 60f);
            if (held) {
                double t = frame / 60.0;
                assertEquals(1.0 - (1.0 + 12.0 * t) * Math.exp(-12.0 * t), a.lift(), .00011);
                assertNotEquals(a.gripSkew(), b.gripSkew());
            }
            assertEquals(a.lift(), b.lift());
            assertEquals(a.freeEdge(), b.freeEdge());
        }
        assertEquals(0f, a.lift());
    }

    @Test void gesturesVaryBetweenLiftsButShareTheSameReadingPoseAndFrameRateIndependentPath() {
        var shape = new GdxPlasticCard.UncoverShape();
        var point = new Vector3();
        var normal = new Vector3();
        var expected = new Vector3();
        shape.set(1f, 0f);
        shape.samplePacket(expected, normal, 100f, 140f, -60f, 60f, 0f);
        for (int seed = 0; seed < 32; seed++) {
            var slow = new GdxPlasticCard.PeekMotion(new SplittableRandom(seed));
            var fast = new GdxPlasticCard.PeekMotion(new SplittableRandom(seed));
            for (int frame = 0; frame < 60; frame++) {
                slow.update(true, 1f / 30f);
                for (int i = 0; i < 8; i++) fast.update(true, 1f / 240f);
                assertEquals(slow.lift(), fast.lift(), .0001f);
                assertEquals(slow.gripSkew(), fast.gripSkew());
            }
            assertEquals(1f, fast.lift());
            shape.set(fast.lift(), 0f, .5f, fast.freeEdge(), fast.gripSkew());
            shape.samplePacket(point, normal, 100f, 140f, -60f, 60f, 0f);
            assertEquals(expected, point);
        }
    }

    @Test void aHeldPeekAbsorbsTheLastDownwardPushBeforeLiftingAgain() {
        for (int fps : new int[]{30, 60, 120, 144, 240}) {
            float dt = 1f / fps;
            var motion = new GdxPlasticCard.PeekMotion(new SplittableRandom(21));
            motion.update(true, dt);
            float grip = motion.gripSkew();
            motion.drag(1f, dt);
            motion.drag(.5f, dt);
            boolean rising = false;
            for (int i = 0; i < 2 * fps; i++) {
                float previous = motion.lift();
                motion.update(true, dt);
                if (i == 0) assertTrue(motion.lift() < previous, "Preserve the downward push");
                if (motion.lift() > previous) rising = true;
                if (rising) assertTrue(motion.lift() >= previous);
                assertTrue(motion.lift() > .43f && motion.lift() <= 1f);
                assertEquals(grip, motion.gripSkew());
            }
            assertEquals(1f, motion.lift());
        }
    }

    @Test void aFastDownwardDragStopsAtTheFeltEvenIfTheKeyIsPressedAgain() {
        var motion = new GdxPlasticCard.PeekMotion();
        motion.drag(.2f, .02f);
        motion.drag(.01f, .02f);
        float grip = motion.gripSkew();
        motion.update(true, 1f / 60f);
        assertEquals(0f, motion.lift());
        assertEquals(0f, motion.freeEdge());
        motion.update(true, 1f / 60f);
        assertTrue(motion.lift() > 0f && motion.lift() < .02f);
        assertEquals(grip, motion.gripSkew());
    }

    @Test void peekStartsAtTheThumbAndKeepsBothSheetsAtFullLength() {
        for (float skew : new float[]{-.8f, -.56f, -.12f, 0f, .12f, .56f, .68f, .8f}) {
            verifyGripShape(skew);
        }
    }

    private static void verifyGripShape(float skew) {
        var shape = new GdxPlasticCard.UncoverShape();
        var point = new Vector3();
        var previous = new Vector3();
        var normal = new Vector3();
        float spacing = GdxPerspectiveTable.pocketLayerHeight(1, 100f);
        for (int step = 0; step <= 40; step++) {
            shape.set(step / 40f, 0f, .5f, 0f, skew);
            for (float layer : new float[]{0f, spacing}) {
                for (float x : new float[]{-60f, 0f, 60f}) {
                    float length = 0f;
                    for (int row = 0; row <= 400; row++) {
                        float z = 140f * row / 400f - 70f;
                        shape.samplePacket(point, normal, 100f, 140f, x, z, layer);
                        if (row <= 75) assertEquals(0f, point.dst(x, layer, z), .001f);
                        assertTrue(point.y >= -.001f);
                        if (row > 0) length += point.dst(previous);
                        previous.set(point);
                    }
                    assertEquals(140f, length, .02f, "The inside card must slide, not shrink");
                }
            }
            shape.samplePacket(previous, normal, 100f, 140f, -50f, 60f, 0f);
            shape.samplePacket(point, normal, 100f, 140f, 50f, 60f, 0f);
            if (step == 16) {
                float lead = previous.y - point.y;
                if (Math.abs(skew) <= .12f) assertTrue(Math.abs(lead) < 1.6f);
                else assertTrue(lead * Math.signum(skew) > 4f && Math.abs(lead) < 10f);
            }
            if (step == 40) assertEquals(previous.y, point.y, .001f);
        }
    }

    @Test void bothLayersCarryTheirPrivateBendIntoTheFirstPublicFrame() {
        var shape = new GdxPlasticCard.UncoverShape();
        var point = new Vector3();
        var held = new Vector3();
        var normal = new Vector3();
        for (float lift : new float[]{0f, .3f, .7f, 1f}) {
            for (float layer : new float[]{0f, GdxPerspectiveTable.pocketLayerHeight(1, 100f)}) {
                for (float x : new float[]{-60f, 60f}) {
                    for (float z : new float[]{-65f, 0f, 65f}) {
                        for (float freeEdge : new float[]{0f, .8f}) {
                            shape.set(lift, 0f, .5f, freeEdge);
                            shape.samplePacket(held, normal, 100f, 140f, x, z, layer);
                            shape.set(lift, .0001f, .52f, freeEdge);
                            shape.samplePacket(point, normal, 100f, 140f, x, z, layer);
                            assertEquals(0f, held.dst(point), .02f);
                        }
                    }
                }
            }
        }
    }

    @Test void aPublicUncoverContinuesThePrivateBendAndFinishesFlat() {
        var shape = new GdxPlasticCard.UncoverShape();
        var peek = new GdxPlasticCard.PeekShape();
        var point = new Vector3(); var normal = new Vector3();
        var reference = new Vector3(); var previous = new Vector3();
        for (float initial : new float[]{0f, .35f, 1f}) {
            peek.set(initial); shape.set(initial, 0f);
            for (int row=0; row<=40; row++) {
                float v=row/40f;
                shape.sample(point,normal,100f,140f,.2f,v);
                peek.sample(reference,100f,140f,.2f,v);
                assertTrue(point.dst(reference) < .001f, "The public gesture must start from the same sheet");
            }
        }
        for(int frame=0; frame<=100; frame++) {
            float turn=frame/100f;
            float extent=.5f*(com.badlogic.gdx.math.MathUtils.cosDeg(7f*turn)
                    + 100f/140f*Math.abs(com.badlogic.gdx.math.MathUtils.sinDeg(7f*turn)));
            shape.set(1f,turn,extent);
            float length=0f;
            for(int row=0; row<=400; row++) {
                shape.sample(point,normal,100f,140f,.2f,row/400f);
                assertTrue(point.y >= -.001f, "The sheet must not penetrate its support");
                if(row>0) length+=point.dst(previous);
                previous.set(point);
            }
            assertEquals(140f,length,.06f,"Uncovering must preserve the card's length");
        }
        shape.set(1f,1f);
        shape.sample(point,normal,100f,140f,.2f,.9f);
        assertEquals(-30f,point.x,.001f);
        assertEquals(-56f,point.z,.001f);
        assertEquals(0f,point.y,.001f);
        assertEquals(-1f,normal.y,.001f);
    }

    @Test void bothSheetsRemainSeparatedByTheirMaterialThicknessDuringUncovering() {
        var shape=new GdxPlasticCard.UncoverShape();
        var point=new Vector3(); var normal=new Vector3();
        var upper=new Vector3(); var tangentPoint=new Vector3();
        float thickness=GdxPlasticCard.thickness(100f)+.10f;
        for(int frame=0;frame<=80;frame++) {
            shape.set(1f,frame/80f,.55f);
            for(int row=0;row<=80;row++) {
                float v=row/80f;
                shape.sample(point,normal,100f,140f,.5f,v);
                upper.set(point).mulAdd(normal,thickness);
                assertEquals(thickness,point.dst(upper),.001f);
                // A neighbouring part of the opposite sheet may never cross
                // the thickness gap, even where the surface curves backwards.
                for(int other=Math.max(0,row-4);other<=Math.min(80,row+4);other++) {
                    shape.sample(tangentPoint,new Vector3(),100f,140f,.5f,other/80f);
                    assertTrue(tangentPoint.dst(upper) >= thickness*.98f);
                }
            }
        }
    }

    @Test void liftingKeepsTheSupportedPartAtItsActualMaterialCoordinates() {
        var shape = new GdxPlasticCard.PeekShape();
        var point = new Vector3(); var normal = new Vector3();
        for (int frame=0; frame<=80; frame++) {
            shape.set(frame/80f);
            for (float u : new float[]{0f,.25f,.5f,.75f,1f}) {
                for (float v : new float[]{0f,.05f,.1f,.199f}) {
                    shape.sample(point,normal,100f,140f,u,v);
                    assertEquals((u-.5f)*100f,point.x,.001f);
                    assertEquals((v-.5f)*140f,point.z,.001f);
                    assertEquals(0f,point.y,.001f);
                    assertEquals(1f,normal.y,.001f);
                }
            }
        }
    }

    @Test void aCompactFanKeepsBothCardsUnstretchedAcrossTheContactLine() {
        var shape = new GdxPlasticCard.PeekShape();
        var point = new Vector3(); var previous = new Vector3();
        float w=100f,h=140f;
        for (int frame=0;frame<=40;frame++) {
            shape.set(frame/40f);
            for (float degrees : new float[]{-3f,3f}) {
                double angle=Math.toRadians(degrees), c=Math.cos(angle), s=Math.sin(angle);
                float offset=degrees<0 ? 18f : -18f;
                for (boolean across : new boolean[]{true,false}) {
                    for (float fixed : new float[]{0f,.25f,.5f,.75f,1f}) {
                        float length=0f;
                        for(int i=0;i<=400;i++) {
                            float u=across?i/400f:fixed, v=across?fixed:i/400f;
                            double x=(u-.5)*w,z=(v-.5)*h;
                            shape.sample(point,w,h,(float)((offset+c*x-s*z)/w+.5),
                                    (float)((s*x+c*z)/h+.5));
                            assertTrue(point.y>=-.001f);
                            if(i>0)length+=point.dst(previous);
                            previous.set(point);
                        }
                        assertEquals(across?w:h,length,.02f,"The fan must not resize the plastic");
                    }
                }
            }
        }
    }

    @Test void pocketUncoverHasBoundedFrameTravelWithoutTheMidGestureStop() {
        var shape=new GdxPlasticCard.UncoverShape();
        var point=new Vector3(); var normal=new Vector3();
        float duration=GdxPlasticCard.uncoverSeconds(.620f);
        int frames=(int)Math.ceil(duration*60);
        var motion = GdxPlasticCard.STANDARD;
        for(float initial:new float[]{0f,.5f,1f}) {
            Vector3[] previous=new Vector3[101];
            float maxStep=0f;
            for(int frame=0;frame<=frames;frame++) {
                float p=frame/(float)frames;
                float lift=GdxPlasticCard.uncoverLift(initial,p,motion);
                float turn=GdxPlasticCard.uncoverTurn(initial,p,motion);
                shape.set(lift,turn,.55f);
                for(int row=0;row<=100;row++) {
                    shape.sample(point,normal,100f,140f,.5f,row/100f);
                    // With the pair braced on its short edge, its tip can rise to
                    // the material distance from that contact during the turnover.
                    assertTrue(point.y >= -.001f && point.y <= (.55f + .5f) * 140f + .001f,
                            "The packet moved below the felt or beyond its physical reach");
                    point.z+=140f*.06f*lift*(1-turn);
                    if(previous[row]!=null) maxStep=Math.max(maxStep,point.dst(previous[row]));
                    else previous[row]=new Vector3();
                    previous[row].set(point);
                }
            }
            // Bound path velocity independently of the selected animation duration.
            // Faster playback legitimately travels farther per frame, but must not
            // introduce a discontinuity into the lift/roll transition.
            assertTrue(maxStep*frames<140f*3.64f,
                    "Discontinuous uncover path at 60 Hz: "+maxStep*frames);
        }
        assertTrue(GdxPlasticCard.uncoverTurn(0f,.42f,motion)>0f);
        assertTrue(GdxPlasticCard.uncoverLift(0f,.42f,motion)
                        < GdxPlasticCard.uncoverLift(0f,1f,motion),
                "Lifting and rolling must overlap instead of stopping between phases");
    }

    @Test void coveredShowdownPairFlexesAndRecoversOnLanding() {
        var shape = new GdxPlasticCard.UncoverShape();
        var point = new Vector3();
        var supported = new Vector3();
        var tip = new Vector3();
        for (long seed = 0; seed < 24; seed++) {
            var motion = GdxPlasticCard.motion(seed);
            float peakBend = 0f;
            for (int frame = 0; frame <= 90; frame++) {
                float progress = frame / 90f;
                shape.set(GdxPlasticCard.uncoverLift(0f, progress, motion),
                        GdxPlasticCard.uncoverTurn(0f, progress, motion), .55f);
                shape.sample(point, supported, 100f, 140f, .5f, 0f);
                shape.sample(point, tip, 100f, 140f, .5f, 1f);
                double cosine = Math.max(-1f, Math.min(1f, supported.dot(tip)));
                float bend = (float) Math.toDegrees(Math.acos(cosine));
                peakBend = Math.max(peakBend, bend);
                if (frame == 90) assertEquals(0f, bend, .01f);
            }
            assertTrue(peakBend > 60f && peakBend < 80f, "Peak bend in degrees: " + peakBend);
        }
    }

    @Test void pocketUncoverSettlesBeforeTheFanStopsAcrossGestureVariations() {
        var shape = new GdxPlasticCard.UncoverShape();
        var point = new Vector3();
        var normal = new Vector3();
        for (float initial : new float[]{0f, 0.5f, 1f}) {
            for (long seed = 0; seed < 24; seed++) {
                var motion = GdxPlasticCard.motion(seed);
                assertEquals(initial, GdxPlasticCard.uncoverLift(initial, 0f, motion), 0f);
                assertEquals(0f, GdxPlasticCard.uncoverTurn(initial, 0f, motion), 0f);
                assertEquals(1f, GdxPlasticCard.uncoverTurn(initial, 1f, motion), 0f);
                float settlingTurn = GdxPlasticCard.uncoverTurn(initial, 0.91f, motion);
                assertTrue(settlingTurn < 1f, "The fan should still be opening at contact");
                shape.set(GdxPlasticCard.uncoverLift(initial, 0.91f, motion), settlingTurn, 0.55f);
                for (int row = 0; row <= 20; row++) {
                    shape.sample(point, normal, 100f, 140f, 0.5f, row / 20f);
                    assertEquals(0f, point.y, 0.08f, "A corner still has to drop onto the felt");
                    assertEquals(-1f, normal.y, 0.001f);
                }
            }
        }
        assertNotEquals(GdxPlasticCard.uncoverTurn(0f, 0.5f, GdxPlasticCard.motion(12)),
                GdxPlasticCard.uncoverTurn(0f, 0.5f, GdxPlasticCard.motion(11)));
    }

    @Test void showdownTintPreservesPrintedArtwork() {
        assertEquals(0f,GdxPerspectiveTable.showdownTintAmount(false));
        assertEquals(.31f,GdxPerspectiveTable.showdownTintAmount(true));
    }
}
