package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.cef.CefApp.CefAppState;
import org.junit.jupiter.api.Test;

class PokerVideoRuntimeSessionTest {
    @Test void onlyVideoEmbedsReceiveTheLocaleOncePerAttachment() {
        var pending = new HashMap<String, String>();
        String attached = "Target.attachedToTarget";
        String changed = "Target.targetInfoChanged";
        String embed = "https://www.youtube.com/embed/ABCDEFGHIJK?hl=es";
        assertNull(PokerVideoRuntime.localeSession(attached, target("page", embed), pending));
        for (String url : List.of("https://www.youtube.com.example.org/embed/ABCDEFGHIJK",
                "https://www.youtube.com/watch?v=ABCDEFGHIJK", "http://www.youtube.com/embed/ABCDEFGHIJK",
                "https://www.youtube.com/embed/ABCDEFGHIJK/other")) {
            assertNull(PokerVideoRuntime.localeSession(attached, target("iframe", url), pending));
            assertTrue(pending.isEmpty());
        }
        assertNull(PokerVideoRuntime.localeSession(attached, target("iframe", ""), pending));
        assertNull(PokerVideoRuntime.localeSession(changed, target("iframe", "about:blank"), pending));
        assertEquals("child", PokerVideoRuntime.localeSession(changed, target("iframe", embed), pending));
        assertNull(PokerVideoRuntime.localeSession(changed, target("iframe", embed), pending));
        assertEquals("child", PokerVideoRuntime.localeSession(attached, target("iframe", embed), pending));
    }

    @Test void closedVideoFramesCannotReceiveDelayedLocaleChanges() {
        var pending = new HashMap<String, String>();
        PokerVideoRuntime.localeSession("Target.attachedToTarget", target("iframe", ""), pending);
        PokerVideoRuntime.localeSession("Target.detachedFromTarget", "{\"sessionId\":\"child\"}", pending);
        assertTrue(pending.isEmpty());
        assertNull(PokerVideoRuntime.localeSession("Target.targetInfoChanged",
                target("iframe", "https://www.youtube.com/embed/ABCDEFGHIJK"), pending));
    }

    private static String target(String type, String url) {
        return """
                {"sessionId":"child","targetInfo":{"targetId":"video","type":"%s","url":"%s"}}
                """.formatted(type, url);
    }

    @Test void onlyTheSelectedHttpsEmbedCanReopenAfterATimelineClick() {
        String id = "ABCDEFGHIJK";
        String embed = "https://www.youtube.com/embed/" + id;
        assertTrue(PokerVideoRuntime.selectedEmbed(embed + "?start=65&enablejsapi=1", id));
        for (String other : List.of("http://www.youtube.com/embed/" + id,
                "https://www.youtube.com.example.org/embed/" + id,
                "https://other@www.youtube.com/embed/" + id,
                "https://www.youtube.com:444/embed/" + id,
                "https://www.youtube.com/watch?v=" + id,
                "https://www.youtube.com/embed/LMNOPQRSTUV",
                embed + "/../other", embed + "%2Fother", "invalid uri")) {
            assertFalse(PokerVideoRuntime.selectedEmbed(other, id), other);
        }
    }

    @Test void nativeStartupHasAVisibleDeadlineBeforeTheDocumentExists() {
        long limit = TimeUnit.SECONDS.toNanos(60);
        long started = 1L;
        assertFalse(PokerVideoOverlay.nativeStartupTimedOut(0L, limit + started));
        assertFalse(PokerVideoOverlay.nativeStartupTimedOut(started, limit));
        assertTrue(PokerVideoOverlay.nativeStartupTimedOut(started, limit + started));
    }

    @Test void asyncNativeStartupFailureBecomesAPlayerError() throws Exception {
        var runtime = interrupted();
        runtime.onCefStateChanged(CefAppState.INITIALIZING);
        assertNull(runtime.initializationError());
        runtime.onCefStateChanged(CefAppState.INITIALIZATION_FAILED);
        assertNotNull(runtime.initializationError());
        assertEquals("REPRODUCTOR NO DISPONIBLE", runtime.state());
    }

    @Test void interruptedBrowserCanResumeItsLastStableAudio() throws Exception {
        var runtime = interrupted();
        runtime.releaseBrowserSession(true);
        assertEquals(false, field(runtime, "resumeMuted"));
        assertEquals(71, field(runtime, "resumeVolume"));
        assertEquals(true, field(runtime, "restoreAudioOnNextSession"));
        assertNull(runtime.documentLoadError());
    }

    @Test void iconReopeningAlwaysStartsMutedEvenAfterABrowserError() throws Exception {
        var runtime = interrupted();
        runtime.releaseBrowserSession(false);
        assertEquals(true, field(runtime, "resumeMuted"));
        assertEquals(100, field(runtime, "resumeVolume"));
        assertEquals(false, field(runtime, "restoreAudioOnNextSession"));
    }

    @Test void aReloadReportsTheDocumentRevisionAndIgnoresItsObsoleteSelection() throws Exception {
        var runtime = interrupted();
        var normal = new PokerVideoSearch.Video("ABCDEFGHIJK", "Normal");
        var shorts = new PokerVideoSearch.Video("LMNOPQRSTUV", "Short", "shorts");
        runtime.replaceVideos(List.of(normal, shorts), "es", true);
        var message = PokerVideoRuntime.class.getDeclaredMethod("handlePlayerMessage", String.class);
        message.setAccessible(true);
        message.invoke(runtime, "READY|0");
        assertEquals(0L, field(runtime, "browserPlaylistRevision"));
        message.invoke(runtime, "INDEX|1:1:1");
        assertEquals(new PokerVideoRuntime.Selection(shorts, 1, 2), runtime.selection());
        message.invoke(runtime, "POSITION|0:42:0");
        assertEquals(new PokerVideoRuntime.Selection(shorts, 1, 2), runtime.selection());
        assertEquals(0, field(runtime, "resumeSeconds"));
    }

    private static PokerVideoRuntime interrupted() throws Exception {
        var constructor = PokerVideoRuntime.class.getDeclaredConstructor(List.class,
                PokerVideoFrameBuffer.class, String.class);
        constructor.setAccessible(true);
        var runtime = (PokerVideoRuntime)constructor.newInstance(List.of(
                new PokerVideoSearch.Video("ABCDEFGHIJK", "Video")), new PokerVideoFrameBuffer(), "es");
        set(runtime, "resumeMuted", false);
        set(runtime, "resumeVolume", 71);
        ((PokerVideoDocumentLoad)field(runtime, "documentLoad")).failed("Renderer stopped");
        return runtime;
    }

    private static Object field(Object target, String name) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
    private static void set(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
