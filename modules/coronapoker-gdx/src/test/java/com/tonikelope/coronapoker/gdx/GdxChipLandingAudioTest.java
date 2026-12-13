package com.tonikelope.coronapoker.gdx;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GdxChipLandingAudioTest {

    private static final String FELT = "misc/chip_drop_felt.wav";
    private static final String GROUP = "misc/chip_stack_group.wav";
    private final GdxChipLandingAudio audio = new GdxChipLandingAudio();

    @Test void isolatedChipsKeepTheirOriginalContactSurface() {
        assertEquals(FELT, audio.contact(new GdxChipLandingAudio.Transfer(), 1, true, FELT, 0).resource());
        assertEquals("misc/chip_stack_mix.wav",
                audio.contact(new GdxChipLandingAudio.Transfer(), 1, false, FELT, 0).resource());
    }

    @Test void chipsLandingOnBareSpotsUseTheSurface() {
        var flow = new GdxChipLandingAudio.Transfer();
        assertEquals(FELT, audio.contact(flow, 3, true, FELT, 0).resource());
        assertNull(audio.contact(flow, 3, true, FELT, 35_000_000L));
        assertEquals("misc/chip_settle_felt.wav",
                audio.contact(flow, 3, true, FELT, 100_000_000L).resource());
    }

    @Test void oneLateFrameDoesNotStackEveryContactOrReplayMissedWaves() {
        var heard = new ArrayList<String>();
        for (int player = 0; player < 3; player++) {
            var flow = new GdxChipLandingAudio.Transfer();
            for (int i = 0; i < 50; i++) {
                var cue = audio.contact(flow, 50, i == 0, FELT, 1_000_000_000L);
                if (cue != null) heard.add(cue.resource());
            }
        }
        assertEquals(List.of(FELT, GROUP), heard);
        assertEquals(GROUP, audio.contact(new GdxChipLandingAudio.Transfer(), 50,
                false, FELT, 2_000_000_000L).resource());
    }

    @Test void payoutFollowsTheWholeFlightAtDifferentFrameRates() {
        for (int fps : new int[]{30, 60, 144}) {
            for (int count : new int[]{32, 50, 150, 500}) {
                List<Long> arrivals = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    double launch = CoronaPokerGdxTable.payoutChipStartSeconds(i, count);
                    long frame = (long) Math.ceil((launch + 1.05) * fps);
                    arrivals.add(frame * 1_000_000_000L / fps);
                }
                checkCoverage(arrivals);
            }
        }
    }

    @Test void spacedAllInWavesStayAudibleEvenWithFewerThanTenChips() {
        for (int count : new int[]{7, 50, 150}) {
            List<Long> arrivals = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int wave = CoronaPokerGdxTable.chipFlightSequenceIndex(i, count);
                arrivals.add(wave * 100_000_000L);
            }
            checkCoverage(arrivals);
        }
    }

    private static void checkCoverage(List<Long> arrivals) {
        var mixer = new GdxChipLandingAudio();
        var flow = new GdxChipLandingAudio.Transfer();
        long last = arrivals.get(0);
        String previousRoll = "";
        int openings = 0;
        int layers = 0;
        for (long now : arrivals) {
            var cue = mixer.contact(flow, arrivals.size(), false, FELT, now);
            if (cue == null) continue;
            if (cue.resource().equals(GROUP)) openings++;
            if (cue.resource().startsWith("misc/chip_roll_")) {
                assertNotEquals(previousRoll, cue.resource());
                previousRoll = cue.resource();
            }
            if (layers > 0) {
                assertTrue(now - last >= 75_000_000L, "repeated overlapping accents");
                assertTrue(now - last <= 255_000_000L, "silent landing waves");
            }
            last = now;
            layers++;
        }
        assertEquals(1, openings);
        assertTrue(layers >= 3);
        assertTrue(arrivals.get(arrivals.size() - 1) - last < 75_000_000L, "missing final wave");
    }
}
