/* Copyright (C) 2027 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import com.sun.net.httpserver.HttpServer;
import java.awt.EventQueue;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.cef.CefBrowserSettings;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.LibGdxCefBrowser;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.lwjgl.opengl.GL11;

/**
 * Run from the repository root with a packaged JAR and installed JCEF.
 * javac -cp target/CoronaPoker_28.39.jar -d target/qa tools/qa/VideoWheelProbe.java
 * java -cp "target/qa;target/CoronaPoker_28.39.jar" com.tonikelope.coronapoker.gdx.VideoWheelProbe
 * On Unix use a colon in the classpath. On macOS also pass -XstartOnFirstThread.
 */
public final class VideoWheelProbe extends ApplicationAdapter {
    private PokerVideoFrameBuffer frames;
    private LibGdxCefBrowser browser;
    private Throwable failure;
    private volatile String report;
    private int generation;
    private PokerVideoOverlay overlay;
    private Rectangle video;
    private final int[] pixels = new int[512 * 288];

    public static void main(String[] args) {
        var config = new Lwjgl3ApplicationConfiguration();
        config.setInitialVisible(false);
        config.disableAudio(true);
        config.setWindowedMode(512, 288);
        var probe = new VideoWheelProbe();
        new Lwjgl3Application(probe, config);
        if (probe.failure != null) throw new AssertionError(probe.failure);
    }

    @Override public void create() {
        Gdx.app.postRunnable(() -> {
            try {
                runProbe();
            } catch (Throwable problem) {
                failure = problem;
            } finally {
                PokerChromium.shutdown();
                Gdx.app.exit();
            }
        });
    }

    private void runProbe() throws Exception {
        byte[] html = Files.readAllBytes(Path.of("tools/qa/video-wheel.html"));
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type", "text/html");
                exchange.sendResponseHeaders(200, html.length);
                exchange.getResponseBody().write(html);
            }
        });
        server.start();
        try {
            var client = PokerChromium.createClient(null);
            // Observe the DOM without attaching DevTools before the first wheel.
            client.addDisplayHandler(new CefDisplayHandlerAdapter() {
                @Override public boolean onConsoleMessage(CefBrowser source, CefSettings.LogSeverity severity,
                        String message, String origin, int line) {
                    if (!message.startsWith("WHEEL ")) return false;
                    report = message.substring(6);
                    return true;
                }
            });
            var closed = new CountDownLatch(1);
            client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
                @Override public void onBeforeClose(CefBrowser closing) {
                    closed.countDown();
                }
            });
            try {
                String url = "http://localhost:" + server.getAddress().getPort() + "/";
                overlay = new PokerVideoOverlay(new PokerVideoFavorites(
                        Path.of("target/wheel-probe.json")), ignored -> {});
                frames = (PokerVideoFrameBuffer) field(overlay, "frameBuffer").get(overlay);
                browser = new LibGdxCefBrowser(client, url, null, new CefBrowserSettings(),
                        frames, 512, 288);
                browser.createImmediately();
                // The outer page can paint its background before the iframe
                // is composited. Wait for the actual Settings button interior.
                await(s -> s.getInt("generation") == 0 && redAt(12, 12) == 221);
                attachOverlay();
                cancelSettingsPress();
                verifyPlaceholder();
                for (int i = 0; i < 30; i++) {
                    click(60);
                    scroll(238, 51);
                    click(180);
                    scroll(204, 34);
                    click(300);
                }
                for (int i = 0; i < 30; i++) {
                    click(60);
                    click(180);
                    scroll(204, 34);
                    click(300);
                }
                System.out.println("PASS: 90 fresh scroll targets in one browser");
            } finally {
                if (browser != null) {
                    field(overlay, "runtime").set(overlay, null);
                    browser.setCloseAllowed();
                    browser.close(true);
                    if (!closed.await(5, TimeUnit.SECONDS)) throw new AssertionError("Browser did not close");
                }
                // onBeforeClose runs inside JCEF cleanup. Like the game, release
                // the client on the EDT after that callback has returned.
                EventQueue.invokeAndWait(() -> PokerChromium.disposeClient(client));
                if (overlay != null) overlay.close();
            }
        } finally {
            server.stop(0);
        }
    }

    private JsonValue await(Predicate<JsonValue> done) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        JsonValue state = null;
        do {
            Thread.sleep(16);
            frames.uploadPendingFrame();
            String result = report;
            if (frames.uploadedFrames() == 0 || result == null) continue;
            state = new JsonReader().parse(result);
            if (state != null && done.test(state)) return state;
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Generation " + generation + " red=" + redAt(210, 80) + " stalled: " + state);
    }

    private static java.lang.reflect.Field field(Object owner, String name) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    // Inject only the local document, keeping production input routing intact.
    private void attachOverlay() throws Exception {
        var constructor = PokerVideoRuntime.class.getDeclaredConstructor(
                List.class, PokerVideoFrameBuffer.class, String.class);
        constructor.setAccessible(true);
        var runtime = constructor.newInstance(List.of(new PokerVideoSearch.Video("local-test1", "Test")), frames, "en");
        field(runtime, "browser").set(runtime, browser);
        field(runtime, "browserCreated").setBoolean(runtime, true);
        field(runtime, "loadingKey").set(runtime, null);
        field(overlay, "runtimeActive").setBoolean(overlay, true);
        field(overlay, "runtime").set(overlay, runtime);
        field(overlay, "hostVisible").setBoolean(overlay, true);
        field(overlay, "minimized").setBoolean(overlay, false);
        var update = PokerVideoOverlay.class.getDeclaredMethod("updateBounds");
        update.setAccessible(true);
        update.invoke(overlay);
        video = (Rectangle) field(overlay, "videoBounds").get(overlay);
    }

    private float worldX(int x) { return video.x + x * video.width / 512; }
    private float worldY(int y) { return video.y + (288 - y) * video.height / 288; }

    private void cancelSettingsPress() throws Exception {
        float px = worldX(60);
        float py = worldY(24);
        overlay.mouseMoved(px, py);
        if (!overlay.touchDown(px, py, 0, 0)) throw new AssertionError("Missed settings press");
        await(s -> s.getInt("downs") == 1);
        if (!overlay.cancelTouch(0, 0)) throw new AssertionError("Lost settings capture");
        // The next real click must create generation one. A release at the
        // press location would already have opened the menu during cancellation.
        await(s -> s.getInt("generation") == 0 && !s.getBoolean("focused"));
    }

    private void verifyPlaceholder() throws Exception {
        var catalog = (PokerVideoCatalog) field(overlay, "catalog").get(overlay);
        catalog.toggleMode();
        if (!catalog.videos().isEmpty()) throw new AssertionError("Expected empty favorites");
        float x = worldX(60), y = worldY(24);
        if (!overlay.mouseMoved(x, y) || !overlay.touchDown(x, y, 0, 0)
                || !overlay.touchUp(x, y, 0, 0) || !overlay.scrolled(x, y, 1)) {
            throw new AssertionError("Input leaked to the game");
        }
        if (field(overlay, "browserFocused").getBoolean(overlay)
                || field(overlay, "videoHovered").getBoolean(overlay)) {
            throw new AssertionError("Hidden player acquired input");
        }
        catalog.toggleMode();
        // The next real click and wheel verify Chromium received neither event.
    }

    private void click(int x) throws Exception {
        float px = worldX(x);
        float py = worldY(24);
        overlay.mouseMoved(px, py);
        overlay.touchDown(px, py, 0, 0);
        overlay.touchUp(px, py, 0, 0);
        generation++;
        var state = await(s -> s.getInt("generation") >= generation);
        if (state.getInt("generation") != generation || state.getInt("downs") != generation + 1
                || (generation == 1 && state.getInt("wheels") != 0)) {
            throw new AssertionError("Unexpected browser input " + state);
        }
    }

    private int redAt(int x, int y) {
        var texture = frames.texture();
        texture.bind();
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        return pixels[y * texture.getWidth() + x] & 255;
    }

    // A DOM replacement can precede its OSR frame. Distinct red channels
    // prevent the previous list from satisfying either texture check.
    private void scroll(int initialRed, int scrolledRed) throws Exception {
        overlay.mouseMoved(worldX(210), worldY(80));
        var before = await(s -> s.getDouble("top") == 0 && s.getInt("range") >= 96
                && redAt(210, 80) == initialRed);
        overlay.scrolled(worldX(210), worldY(80), .5f);
        await(s -> s.getInt("wheelTarget") == generation
                && s.getInt("wheels") == before.getInt("wheels") + 1
                && s.getDouble("top") >= 40 && s.getDouble("top") < 64
                && s.getDouble("other") == 0 && s.getDouble("outer") == 0
                && (!before.getBoolean("focused") || s.getBoolean("focused"))
                && s.getString("button").equals(before.getString("button")) && redAt(210, 80) == scrolledRed);
    }
}
