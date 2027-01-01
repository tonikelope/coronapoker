/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.tonikelope.coronapoker.core.PreferencesService;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALLwjgl3Audio;
import com.badlogic.gdx.utils.IntMap;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import java.util.Objects;
import java.util.Properties;

/** Shared GDX view of CoronaPoker's persisted master sound switch. */
final class GdxAudioControl {

    private static final Object SESSION_LOCK = new Object();
    private static Boolean sessionEnabled;
    private final Properties properties;
    private final PreferencesService preferences;

    GdxAudioControl(Properties properties, PreferencesService preferences) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.preferences = preferences;
        synchronized (SESSION_LOCK) {
            if (sessionEnabled == null) {
                sessionEnabled = !Boolean.getBoolean("coronapoker.gdx.silent")
                        && Boolean.parseBoolean(
                                properties.getProperty("sonidos", "true"));
            }
        }
        syncListener();
    }

    // The game owns one OpenAL context. Muting the listener leaves every
    // sample clock running, including streaming music, TTS and MOD cues.
    // JCEF owns a separate output and keeps its own controls.
    void syncListener() {
        if (Gdx.audio instanceof OpenALLwjgl3Audio && ALC10.alcGetCurrentContext() != 0L) {
            AL10.alListenerf(AL10.AL_GAIN, enabled() ? 1f : 0f);
        }
    }

    // One entry per hardware source, never per event. libGDX recycles
    // sources, so validate the playback ID before changing a live gain.
    private record Effect(long id, float gain) {}
    private final IntMap<Effect> effects = new IntMap<>();

    long play(Sound sound, float gain, float pitch, float master, boolean loop) {
        long id = loop ? sound.loop(gain * master, pitch, 0f)
                : sound.play(gain * master, pitch, 0f);
        if (id >= 0 && Gdx.audio instanceof OpenALLwjgl3Audio audio) {
            int source = audio.getSourceId(id);
            if (source > 0) effects.put(source, new Effect(id, gain));
        }
        return id;
    }

    void refreshEffects(float master) {
        if (!(Gdx.audio instanceof OpenALLwjgl3Audio audio)) return;
        var entries = effects.entries();
        while (entries.hasNext()) {
            var entry = entries.next();
            Effect effect = entry.value;
            if (audio.getSourceId(effect.id) != entry.key
                    || AL10.alGetSourcei(entry.key, AL10.AL_SOURCE_STATE) == AL10.AL_STOPPED) {
                entries.remove();
            } else {
                audio.setSoundGain(effect.id, effect.gain * master);
            }
        }
    }

    boolean enabled() {
        synchronized (SESSION_LOCK) {
            return sessionEnabled;
        }
    }

    boolean toggle() {
        return toggle(true);
    }

    boolean toggle(boolean persist) {
        return setEnabled(!enabled(), persist);
    }

    boolean setEnabled(boolean enabled) {
        return setEnabled(enabled, true);
    }

    boolean setEnabled(boolean enabled, boolean persist) {
        restoreSessionEnabled(enabled);
        properties.setProperty("sonidos", Boolean.toString(enabled));
        if (persist && preferences != null) {
            preferences.saveDeferred();
        }
        return enabled;
    }

    void restoreSessionEnabled(boolean enabled) {
        synchronized (SESSION_LOCK) {
            sessionEnabled = enabled;
        }
        syncListener();
    }
}
