package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Graphics;
import com.tonikelope.coronapoker.core.CoronaPokerApplication;
import com.tonikelope.coronapoker.core.IdentityTrustStore;
import com.tonikelope.coronapoker.core.PreferencesService;
import com.tonikelope.coronapoker.core.media.ModMediaCatalog;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class GdxFramePacingWiringTest {

    @Test
    void launcherUsesTheTargetMonitorAndConfiguresBothPacingControls()
            throws Exception {
        String source = source("GdxLauncher.java");

        assertTrue(source.contains("getPrimaryMonitor()"));
        assertTrue(source.contains("getDisplayMode(\n                targetMonitor)"));
        assertTrue(source.contains(
                "config.useVsync(presentationSettings.vsyncEnabled())"));
        assertTrue(source.contains(
                "config.setForegroundFPS(presentationSettings.effectiveFrameRateLimit("));
        assertTrue(source.contains("config.setIdleFPS(30)"));
        assertFalse(source.contains("fastestDisplayMode()"),
                "initial pacing must describe the monitor that owns the window");
    }

    @Test
    void manualCapWithoutVsyncSkipsMonitorQueriesAndResumesThemWhenNeeded(@TempDir Path temp)
            throws Exception {
        AtomicInteger refreshRate = new AtomicInteger(144);
        AtomicInteger monitorQueries = new AtomicInteger();
        List<Integer> caps = new ArrayList<>();
        List<Boolean> swapIntervals = new ArrayList<>();
        var monitor = new Graphics.Monitor(0, 0, "Test display") {};
        var graphics = (Graphics) Proxy.newProxyInstance(Graphics.class.getClassLoader(),
                new Class<?>[]{Graphics.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getMonitor" -> {
                        monitorQueries.incrementAndGet();
                        yield monitor;
                    }
                    case "getDisplayMode" -> new Graphics.DisplayMode(1920, 1080, refreshRate.get(), 32) {};
                    case "setForegroundFPS" -> {
                        caps.add((Integer) args[0]);
                        yield null;
                    }
                    case "setVSync" -> {
                        swapIntervals.add((Boolean) args[0]);
                        yield null;
                    }
                    default -> throw new AssertionError(method);
                });
        var update = GdxApplicationShell.class.getDeclaredMethod("updateForegroundFrameRate", float.class);
        update.setAccessible(true);
        Graphics original = Gdx.graphics;
        try (var prefs = new PreferencesService(temp.resolve("settings.properties"))) {
            var properties = prefs.properties();
            properties.setProperty(GdxFrameRateLimit.KEY, "120");
            properties.setProperty(GdxFrameRateLimit.MODE_KEY, "false");
            properties.setProperty("gdx_vsync", "false");
            var settings = new GdxGamePresentationSettings(prefs, ModMediaCatalog.discover(temp));
            var shell = new GdxApplicationShell(new String[0], 60, new CoronaPokerApplication(List.of()),
                    request -> { throw new AssertionError("Unexpected lobby request"); },
                    new GdxGameLogSink(), settings, new GdxGameText("en"),
                    language -> {}, IdentityTrustStore.unavailable());
            Gdx.graphics = graphics;

            update.invoke(shell, 0f);
            update.invoke(shell, 0.4f);
            assertEquals(0, monitorQueries.get());
            assertEquals(List.of(120), caps);

            properties.setProperty(GdxFrameRateLimit.MODE_KEY, "true");
            update.invoke(shell, 0f);
            update.invoke(shell, 0.1f);
            assertEquals(1, monitorQueries.get());
            refreshRate.set(165);
            shell.windowDragging(true);
            shell.requestMonitorRefresh();
            update.invoke(shell, 11f);
            assertEquals(1, monitorQueries.get(), "do not probe during a native window move");
            shell.windowDragging(false);
            update.invoke(shell, 0f);
            update.invoke(shell, 0.3f);
            assertEquals(2, monitorQueries.get());
            assertEquals(List.of(120, 144, 165), caps);

            properties.setProperty(GdxFrameRateLimit.MODE_KEY, "false");
            update.invoke(shell, 0.4f);
            assertEquals(2, monitorQueries.get());
            refreshRate.set(60);
            properties.setProperty("gdx_vsync", "true");
            update.invoke(shell, 0f);
            assertEquals(3, monitorQueries.get());
            assertEquals(List.of(120, 144, 165, 120, 61), caps);

            refreshRate.set(144);
            update.invoke(shell, 9f);
            shell.updateFrameRateHand(7);
            update.invoke(shell, 3f);
            assertEquals(3, monitorQueries.get(), "no probe within a hand even after the interval");
            shell.updateFrameRateHand(8);
            update.invoke(shell, 0f);
            assertEquals(4, monitorQueries.get());
            assertEquals(120, caps.get(caps.size() - 1));

            properties.setProperty("gdx_vsync", "false");
            update.invoke(shell, 0.4f);
            assertEquals(4, monitorQueries.get());
            refreshRate.set(0);
            properties.setProperty("gdx_vsync", "true");
            update.invoke(shell, 0f);
            assertEquals(5, monitorQueries.get());
            assertEquals(120, caps.get(caps.size() - 1), "preserve the last valid refresh rate");

            refreshRate.set(75);
            shell.windowPositionChanged();
            update.invoke(shell, 0.16f);
            shell.windowPositionChanged();
            update.invoke(shell, 0.20f);
            assertEquals(5, monitorQueries.get(), "coalesce successive GLFW window positions");
            update.invoke(shell, 0.06f);
            assertEquals(6, monitorQueries.get());
            assertEquals(76, caps.get(caps.size() - 1));
            assertEquals(List.of(false, true, false, true), swapIntervals);
        } finally {
            Gdx.graphics = original;
        }
    }

    @Test
    void shellAppliesLiveChangesOnlyWhenTheirEffectiveValueChanges()
            throws Exception {
        String source = source("GdxApplicationShell.java");
        int pacingStart = source.indexOf(
                "private void updateForegroundFrameRate(float delta)");
        int vsyncStart = source.indexOf(
                "private void applySelectedVsync(boolean force)", pacingStart);
        int nextMethod = source.indexOf("boolean audioOutputAvailable()",
                vsyncStart);
        assertTrue(pacingStart >= 0 && vsyncStart > pacingStart
                && nextMethod > vsyncStart);

        String pacing = source.substring(pacingStart, vsyncStart);
        assertTrue(pacing.contains(
                "GdxDisplayModeController.monitorRefreshRate(Gdx.graphics)"));
        assertTrue(pacing.contains("frameRateMonitorRefresh = refreshRate"));
        assertTrue(pacing.contains("target != appliedForegroundFps"));
        assertTrue(pacing.contains("Gdx.graphics.setForegroundFPS(target)"));

        String vsync = source.substring(vsyncStart, nextMethod);
        assertTrue(vsync.contains("appliedVsync != selected"));
        assertTrue(vsync.contains("Gdx.graphics.setVSync(selected)"));

        int renderStart = source.indexOf("public void render()");
        int sceneSelection = source.indexOf(
                "CoronaPokerGdxTable intro = startupIntro", renderStart);
        int pacingCall = source.indexOf(
                "updateForegroundFrameRate(Math.min(", renderStart);
        assertTrue(renderStart >= 0 && pacingCall > renderStart
                && sceneSelection > pacingCall,
                "pacing must be applied before selecting any active scene");
        assertTrue(source.contains("public void resize(int width, int height)"
                + " {\n        // A window can cross"));
        assertTrue(source.contains("applySelectedVsync(true);"));
        assertEquals(1, occurrences(source,
                "Gdx.graphics.setForegroundFPS(target)"));
        assertEquals(1, occurrences(source,
                "Gdx.graphics.setVSync(selected)"));
    }

    private static int occurrences(String source, String token) {
        int count = 0;
        int offset = 0;
        while ((offset = source.indexOf(token, offset)) >= 0) {
            count++;
            offset += token.length();
        }
        return count;
    }

    private static String source(String file) throws Exception {
        return Files.readString(Path.of("src/main/java/com/tonikelope/"
                + "coronapoker/gdx/" + file), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
    }
}
