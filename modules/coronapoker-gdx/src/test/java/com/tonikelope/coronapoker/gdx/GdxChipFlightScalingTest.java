package com.tonikelope.coronapoker.gdx;

import com.tonikelope.coronapoker.table.TableVisualEvent;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GdxChipFlightScalingTest {

    @Test
    void allInFitsThreeSecondsIncludingDelayWithoutChangingShortBets() {
        for (boolean perspective : new boolean[]{false, true}) {
            for (int count = 1; count <= 500; count++) {
                var event = new TableVisualEvent.PlayerAction(1, "player",
                        TableVisualEvent.PlayerAction.ActionKind.ALL_IN, "ALL_IN",
                        count, count, 0d, count, count);
                var chips = java.util.Collections.nCopies(count,
                        new CoronaPokerGdxTable.VisualChipSpec(1d, 2));
                var action = new CoronaPokerGdxTable.LiveActionChip(event, 0L, true, chips, perspective);
                var stream = perspective ? CoronaPokerGdxTable.actionStream(count) : null;
                int lanes = CoronaPokerGdxTable.chipFlightLaneCount(count);
                float delay = .12f * CoronaPokerGdxTable.betFlightTimeScale(perspective, count);
                int last = count - 1;
                float end = perspective ? delay + stream.launch(last) + stream.duration()
                        : delay + last / lanes * .065f + (.92f + last / lanes * .035f);
                float scale = Math.min(1f, 3f / end);
                assertEquals(count, action.chips.size());
                assertTrue(action.complete(3f), "3D=" + perspective + " count=" + count);
                assertFalse(action.complete(Math.min(end, 3f) - .0001f));
                assertEquals(count, action.landedContribution(3f));
                for (int i = 0; i < count; i++) {
                    var chip = action.chips.get(i);
                    float start = delay + (perspective ? stream.launch(i) : i / lanes * .065f);
                    float duration = perspective ? stream.duration() : .92f + i / lanes * .035f;
                    float tolerance = scale == 1f ? 0f : .000001f;
                    assertEquals(start * scale, chip.startSeconds, tolerance);
                    assertEquals(duration * scale, chip.durationSeconds, tolerance);
                }
            }
        }
    }

    @Test
    void actionFlightSpeedChangesGraduallyAcrossEveryLaneThreshold() {
        float previous = .92f;
        for (int count = 1; count <= 500; count++) {
            var stream = CoronaPokerGdxTable.actionStream(count);
            assertTrue(stream.duration() <= previous && previous - stream.duration() <= .01001f);
            assertTrue(stream.duration() >= .415f);
            if (count > 1) assertTrue(stream.gap() >= .012f);
            int lanes = CoronaPokerGdxTable.chipFlightLaneCount(count);
            int last = count - 1;
            float expected = (.92f + (last / lanes) * .035f
                    + last / (float) lanes * .065f * (lanes > 2 ? 1.42f : 1f))
                    * (lanes > 1 ? .88f : 1f);
            assertEquals(expected, stream.launch(last) + stream.duration(), .00001f);
            previous = stream.duration();
        }
        assertEquals(.415f, CoronaPokerGdxTable.actionStream(52).duration());
    }


    @Test
    void perspectiveShortensOnlyMultiLaneBets() {
        assertEquals(1f, CoronaPokerGdxTable.betFlightTimeScale(true, 1));
        assertEquals(1f, CoronaPokerGdxTable.betFlightTimeScale(true, 7));
        assertEquals(.88f, CoronaPokerGdxTable.betFlightTimeScale(true, 8));
        assertEquals(.88f, CoronaPokerGdxTable.betFlightTimeScale(true, 162));
        assertEquals(1f, CoronaPokerGdxTable.betFlightTimeScale(false, 162));
    }

    @Test
    void paymentsUseFiveStableDenominationColors() {
        for (double amount : new double[]{0.1d, 0.2d, 0.5d, 1d,
            1.7d, 3d}) {
            for (long seed = 0; seed < 64; seed++) {
                for (CoronaPokerGdxTable.VisualChipSpec chip
                        : CoronaPokerGdxTable.dynamicVisualChips(
                                amount, 0.1d, seed)) {
                    int expectedColor = switch ((int) Math.round(
                            chip.amount() * 100d)) {
                        case 10 -> 1;
                        case 20 -> 3;
                        case 50 -> 0;
                        case 100 -> 2;
                        case 250 -> 4;
                        default -> throw new AssertionError(
                                "Unexpected denomination " + chip.amount());
                    };
                    assertEquals(expectedColor, chip.color());
                }
            }
        }
    }

    @Test
    void bigBlindAlwaysUsesOneGoldChip() {
        for (long seed = 0; seed < 64; seed++) {
            List<CoronaPokerGdxTable.VisualChipSpec> chips
                    = CoronaPokerGdxTable.dynamicVisualChips(
                            0.2d, 0.1d, seed);
            assertEquals(List.of(new CoronaPokerGdxTable.VisualChipSpec(
                    0.2d, 3)), chips);
        }
    }

    @Test
    void paymentCompositionIsMinimumExactAndIndependentOfSeed() {
        double[] amounts = {0.1d, 0.2d, 0.5d, 1d, 1.7d, 3d, 10d, 25d};
        int[] minimumCounts = {1, 1, 1, 1, 3, 3, 10, 25};
        for (int amountIndex = 0; amountIndex < amounts.length;
                amountIndex++) {
            List<CoronaPokerGdxTable.VisualChipSpec> baseline
                    = sortedComposition(amounts[amountIndex], 0L);
            assertEquals(minimumCounts[amountIndex], baseline.size());
            assertEquals(amounts[amountIndex], baseline.stream()
                    .mapToDouble(CoronaPokerGdxTable.VisualChipSpec::amount)
                    .sum(), 0.000_001d);
            for (long seed = 1; seed < 64; seed++) {
                assertEquals(baseline,
                        sortedComposition(amounts[amountIndex], seed));
            }
        }
    }

    @Test
    void onlyTheFlightOrderVaries() {
        Set<List<CoronaPokerGdxTable.VisualChipSpec>> launchOrders
                = new HashSet<>();
        List<CoronaPokerGdxTable.VisualChipSpec> expected = List.of(
                new CoronaPokerGdxTable.VisualChipSpec(0.1d, 1),
                new CoronaPokerGdxTable.VisualChipSpec(0.2d, 3),
                new CoronaPokerGdxTable.VisualChipSpec(0.5d, 0),
                new CoronaPokerGdxTable.VisualChipSpec(1d, 2));
        for (long seed = 0; seed < 64; seed++) {
            List<CoronaPokerGdxTable.VisualChipSpec> chips
                    = CoronaPokerGdxTable.dynamicVisualChips(
                            1.8d, 0.1d, seed);
            assertEquals(expected, chips.stream()
                    .sorted((left, right) -> Double.compare(
                            left.amount(), right.amount())).toList());
            launchOrders.add(chips);
        }
        assertTrue(launchOrders.size() > 1);
    }

    @Test
    void oddCentRemaindersRemainExactWithoutAnExtraChip() {
        List<CoronaPokerGdxTable.VisualChipSpec> chips
                = CoronaPokerGdxTable.dynamicVisualChips(
                        0.15d, 0.1d, 7L);
        assertEquals(1, chips.size());
        assertEquals(0.15d, chips.get(0).amount(), 0.000_001d);
        assertEquals(1, chips.get(0).color());
        assertTrue(CoronaPokerGdxTable.dynamicVisualChips(
                0d, 0.1d, 7L).isEmpty());
        assertTrue(CoronaPokerGdxTable.dynamicVisualChips(
                -1d, 0.1d, 7L).isEmpty());
        assertTrue(CoronaPokerGdxTable.dynamicVisualChips(
                Double.NaN, 0.1d, 7L).isEmpty());
    }

    @Test
    void rebuyPackKeepsAllFourFamiliesAndOnlyVariesItsOrder() {
        Set<List<CoronaPokerGdxTable.VisualChipSpec>> orders = new HashSet<>();
        for (long seed = 0; seed < 32; seed++) {
            List<CoronaPokerGdxTable.VisualChipSpec> chips
                    = CoronaPokerGdxTable.rebuyVisualChips(
                            10d, 0.1d, seed);
            assertEquals(21, chips.size());
            assertEquals(Set.of(0, 1, 2, 3), chips.stream()
                    .map(CoronaPokerGdxTable.VisualChipSpec::color)
                    .collect(java.util.stream.Collectors.toSet()));
            assertEquals(10d, chips.stream()
                    .mapToDouble(CoronaPokerGdxTable.VisualChipSpec::amount)
                    .sum(), 0.000_001d);
            orders.add(chips);
        }
        assertTrue(orders.size() > 1);
    }

    @Test
    void surfaceImpactUsesTheLandingPileLevel() {
        int column = 0;
        int capacity = GdxTableChipRack.CHIPS_PER_PILE;
        var rack = GdxTableChipSlots.pot();
        int[] counts = new int[GdxChipDenominations.COLUMN_COUNT];
        counts[column] = capacity + 2;
        rack.arrange(counts);
        assertTrue(CoronaPokerGdxTable.chipLandingOnSurface(rack, column, 0));
        assertFalse(CoronaPokerGdxTable.chipLandingOnSurface(rack, column, 1));
        assertTrue(CoronaPokerGdxTable.chipLandingOnSurface(rack, column, capacity));
        assertFalse(CoronaPokerGdxTable.chipLandingOnSurface(rack, column, capacity + 1));
        assertTrue(CoronaPokerGdxTable.chipLandingOnSurface(null, column, 0));
        assertFalse(CoronaPokerGdxTable.chipLandingOnSurface(null, column, capacity));
    }

    @Test
    void eachTableMaterialHasABundledImpact() {
        String wood = CoronaPokerGdxTable.chipSurfaceImpactResource("madera", false);
        String felt = CoronaPokerGdxTable.chipSurfaceImpactResource("verde", false);
        assertEquals("misc/chip_drop_wood.wav", wood);
        assertEquals("misc/chip_drop_felt.wav", felt);
        assertEquals(felt, CoronaPokerGdxTable.chipSurfaceImpactResource("madera", true));
        assertTrue(GdxGameAudioResources.available(null, wood));
        assertTrue(GdxGameAudioResources.available(null, felt));
    }

    @Test
    void largePaymentsAddParallelLanesGraduallyUpToSix() {
        assertEquals(1, CoronaPokerGdxTable.chipFlightLaneCount(7));
        assertEquals(2, CoronaPokerGdxTable.chipFlightLaneCount(8));
        assertEquals(2, CoronaPokerGdxTable.chipFlightLaneCount(13));
        assertEquals(3, CoronaPokerGdxTable.chipFlightLaneCount(14));
        assertEquals(3, CoronaPokerGdxTable.chipFlightLaneCount(27));
        assertEquals(4, CoronaPokerGdxTable.chipFlightLaneCount(28));
        assertEquals(5, CoronaPokerGdxTable.chipFlightLaneCount(42));
        assertEquals(6, CoronaPokerGdxTable.chipFlightLaneCount(60));
        assertEquals(6, CoronaPokerGdxTable.chipFlightLaneCount(200));

        assertEquals(0, CoronaPokerGdxTable.chipFlightSequenceIndex(0, 8));
        assertEquals(0, CoronaPokerGdxTable.chipFlightSequenceIndex(1, 8));
        assertEquals(1, CoronaPokerGdxTable.chipFlightSequenceIndex(2, 8));
        assertEquals(0, CoronaPokerGdxTable.chipFlightSequenceIndex(2, 14));
        assertEquals(1, CoronaPokerGdxTable.chipFlightSequenceIndex(3, 14));
    }

    @Test
    void payoutKeepsOneStreamButIncreasesItsChipThroughput() {
        assertEquals(1, CoronaPokerGdxTable.payoutChipBurstSize(24));
        assertEquals(2, CoronaPokerGdxTable.payoutChipBurstSize(25));
        assertEquals(2, CoronaPokerGdxTable.payoutChipBurstSize(49));
        assertEquals(3, CoronaPokerGdxTable.payoutChipBurstSize(50));
        assertEquals(3, CoronaPokerGdxTable.payoutChipBurstSize(89));
        assertEquals(4, CoronaPokerGdxTable.payoutChipBurstSize(90));
        assertEquals(4, CoronaPokerGdxTable.payoutChipBurstSize(200));

        assertEquals(0, CoronaPokerGdxTable.payoutChipSequenceIndex(0, 25));
        assertEquals(0, CoronaPokerGdxTable.payoutChipSequenceIndex(1, 25));
        assertEquals(1, CoronaPokerGdxTable.payoutChipSequenceIndex(2, 25));
        assertEquals(0, CoronaPokerGdxTable.payoutChipSequenceIndex(3, 90));
        assertEquals(1, CoronaPokerGdxTable.payoutChipSequenceIndex(4, 90));
    }

    @Test
    void densePayoutsRemainShort() {
        assertEquals(1.23f,
                CoronaPokerGdxTable.payoutFlowDurationSeconds(1), 0.000_01f);
        assertEquals(1.72f,
                CoronaPokerGdxTable.payoutFlowDurationSeconds(30), 0.000_01f);
        assertEquals(1.895f,
                CoronaPokerGdxTable.payoutFlowDurationSeconds(60), 0.000_01f);
        assertEquals(2.07f,
                CoronaPokerGdxTable.payoutFlowDurationSeconds(100), 0.000_01f);
        assertEquals(2.945f,
                CoronaPokerGdxTable.payoutFlowDurationSeconds(200), 0.000_01f);

    }

    @Test
    void parallelTimingFormsOneCompactOverlappingVisualStream() {
        assertEquals(0f, CoronaPokerGdxTable.chipFlightLaneSlot(0, 7));
        assertEquals(-0.5f, CoronaPokerGdxTable.chipFlightLaneSlot(0, 8));
        assertEquals(0.5f, CoronaPokerGdxTable.chipFlightLaneSlot(1, 8));
        assertEquals(-1f, CoronaPokerGdxTable.chipFlightLaneSlot(0, 14));
        assertEquals(0f, CoronaPokerGdxTable.chipFlightLaneSlot(1, 14));
        assertEquals(1f, CoronaPokerGdxTable.chipFlightLaneSlot(2, 14));

        for (float progress : new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}) {
            float left = CoronaPokerGdxTable.chipFlightLaneLateralOffset(
                    -0.5f, progress);
            float right = CoronaPokerGdxTable.chipFlightLaneLateralOffset(
                    0.5f, progress);
            float diameter = CoronaPokerGdxTable.liveFlyingChipSize(progress);
            float overlap = diameter - (right - left);
            assertEquals(diameter * 0.44f, overlap, 0.000_01f,
                    "simultaneous chips must read as one overlapping stream");
            assertTrue(overlap > 0f && overlap < diameter / 2f,
                    "colours and rotations must remain individually readable");
        }
    }

    private static List<CoronaPokerGdxTable.VisualChipSpec> sortedComposition(
            double amount, long seed) {
        return CoronaPokerGdxTable.dynamicVisualChips(amount, 0.1d, seed)
                .stream().sorted((left, right) -> {
                    int byAmount = Double.compare(left.amount(), right.amount());
                    return byAmount != 0 ? byAmount
                            : Integer.compare(left.color(), right.color());
                }).toList();
    }
}
