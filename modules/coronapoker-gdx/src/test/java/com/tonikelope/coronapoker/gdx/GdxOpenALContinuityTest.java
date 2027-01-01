/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Files;
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALLwjgl3Audio;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.AL11.AL_SEC_OFFSET;

class GdxOpenALContinuityTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "ALSOFT_DRIVERS", matches = "null")
    void muteLeavesTheRealShuffleAndOverlappingEffectsOnTheirSampleClocks() throws Exception {
        var previous = Gdx.audio;
        var audio = new OpenALLwjgl3Audio(8, 512, 9);
        Gdx.audio = audio;
        var control = new GdxAudioControl(new Properties(), null);
        boolean saved = control.enabled();
        try {
            var tracks = GdxShuffleAudio.tracks(new Lwjgl3Files().classpath("sounds/misc/shuffle.wav"));
            var motion = GdxShuffleGeometry.Motion.FULL_DECK;
            var sound = audio.newSound(tracks.files().get(motion));
            control.setEnabled(false, false);
            long loop = control.play(sound, .62f, 1f, 0f, true);
            long once = control.play(sound, .4f, 1f, 0f, false);
            int source = audio.getSourceId(loop);
            assertTrue(source > 0);
            assertNotEquals(source, audio.getSourceId(once));
            control.refreshEffects(.5f);
            assertEquals(.31f, alGetSourcef(source, AL_GAIN), .001f);
            assertEquals(.2f, alGetSourcef(audio.getSourceId(once), AL_GAIN), .001f);
            long start = System.nanoTime();
            for (float part : new float[]{0f, .25f, .5f, .75f, .95f}) {
                float target = part * motion.duration();
                while (alGetSourcef(source, AL_SEC_OFFSET) < target && System.nanoTime()-start < 5_000_000_000L)
                    Thread.sleep(3);
                float position = alGetSourcef(source, AL_SEC_OFFSET);
                assertEquals(target, position, .07f);
                for (int i = 0; i < 10; i++) {
                    control.setEnabled(true, false);
                    assertEquals(1f, alGetListenerf(AL_GAIN));
                    control.setEnabled(false, false);
                    assertEquals(0f, alGetListenerf(AL_GAIN));
                }
                assertEquals(source, audio.getSourceId(loop));
                assertEquals(position, alGetSourcef(source, AL_SEC_OFFSET), .05f);
                System.out.printf("OpenAL %.2f -> %.3fs%n", part, position);
            }
            Thread.sleep(250);
            new GdxAudioControl(new Properties(), null).setEnabled(true, false);
            assertEquals(AL_STOPPED, alGetSourcei(audio.getSourceId(once), AL_SOURCE_STATE));
            assertEquals(AL_PLAYING, alGetSourcei(source, AL_SOURCE_STATE));
            sound.stop();
            for (int i = 0; i < 512; i++) {
                long id = control.play(sound, .5f, 1f, 1f, false);
                assertTrue(id >= 0);
                sound.stop(id);
            }
            long reused = sound.loop(.75f);
            control.refreshEffects(0f);
            assertEquals(.75f, alGetSourcef(audio.getSourceId(reused), AL_GAIN), .001f);
            sound.dispose();
            assertEquals(AL_NO_ERROR, alGetError());
        } finally {
            control.restoreSessionEnabled(saved);
            Gdx.audio = previous;
            audio.dispose();
        }
    }
}
