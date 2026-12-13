package com.tonikelope.coronapoker.gdx;

import com.tonikelope.coronapoker.gdx.GdxChipLandingAudio.Cue;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GdxChipLandingAudioTest {

    @Test void isolatedChipsKeepTheirOriginalContactSurface() {
        assertEquals(Cue.SURFACE, new GdxChipLandingAudio().contact(1, true, 0));
        assertEquals(Cue.PILE, new GdxChipLandingAudio().contact(1, false, 0));
    }

    @Test void threeChipsProduceOneSurfaceHitAndOnePileSample() {
        assertEquals(List.of(Cue.SURFACE, Cue.SMALL_GROUP), payout(3, false));
    }

    @Test void payoutOf32ChipsHasOnePileSampleAndTwoQuietSettlingContacts() {
        assertEquals(List.of(Cue.SURFACE, Cue.LARGE_GROUP, Cue.SETTLE, Cue.LAST_SETTLE),
                payout(32, false));
    }

    @Test void oneLateFrameDoesNotStackEveryContactOrPlaySettlingSoundsTogether() {
        assertEquals(List.of(Cue.SURFACE, Cue.LARGE_GROUP), payout(32, true));
    }

    @Test void chipsLandingOnSeparateBareSpotsKeepTheSurfaceSound() {
        var audio = new GdxChipLandingAudio();
        assertEquals(Cue.SURFACE, audio.contact(3, true, 0));
        assertEquals(Cue.SILENT, audio.contact(3, true, 35_000_000L));
        assertEquals(Cue.SOFT_SURFACE, audio.contact(3, true, 70_000_000L));
    }

    private static List<Cue> payout(int chipCount, boolean lateFrame) {
        var audio = new GdxChipLandingAudio();
        var cues = new ArrayList<Cue>();
        for (int chip = 0; chip < chipCount; chip++) {
            long frame = lateFrame ? 1_000_000_000L
                    : Math.round(CoronaPokerGdxTable.payoutChipStartSeconds(chip, chipCount) * 1_000_000_000d);
            Cue cue = audio.contact(chipCount, chip == 0, frame);
            if (cue != Cue.SILENT) cues.add(cue);
        }
        return cues;
    }
}
