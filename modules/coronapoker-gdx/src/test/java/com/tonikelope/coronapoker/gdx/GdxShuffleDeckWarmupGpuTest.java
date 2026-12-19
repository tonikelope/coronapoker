/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.badlogic.gdx.graphics.Texture;
import com.tonikelope.coronapoker.core.PreferencesService;
import com.tonikelope.coronapoker.core.media.ModMediaCatalog;
import com.tonikelope.coronapoker.table.TableSnapshot;
import com.tonikelope.coronapoker.table.TableVisualEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.glfw.GLFW;

import static org.junit.jupiter.api.Assertions.*;

@Tag("certification")
class GdxShuffleDeckWarmupGpuTest {
    @Test
    void changedDeckIsReadyBeforeTheTiltedShuffleAndReusesItsUploadedFaces(@TempDir Path dir)
            throws Exception {
        // A separate custom back must be available before the first table
        // draw even with MSAA off (no fold pass to hide a synchronous load).
        var custom = Files.createDirectories(dir.resolve("mod/decks/custom/hq"));
        Files.writeString(dir.resolve("mod/mod.xml"), """
                <mod><name>Test</name><version>1</version>
                  <updateurl>https://example.test/mod-version.txt</updateurl>
                  <updatepassword>secret</updatepassword>
                </mod>
                """);
        try (var back = getClass().getResourceAsStream("/images/decks/goliat/hq/trasera.jpg")) {
            Files.copy(java.util.Objects.requireNonNull(back), custom.resolve("trasera.jpg"));
        }
        Files.copy(custom.resolve("trasera.jpg"), custom.resolve("A_C.jpg"));
        var config = new Lwjgl3ApplicationConfiguration();
        config.setInitialVisible(false);
        config.setWindowedMode(640, 400);
        config.setForegroundFPS(120);
        config.disableAudio(true);
        var failure = new AtomicReference<Throwable>();

        try (var prefs = new PreferencesService(dir.resolve("settings.properties"))) {
            prefs.start();
            prefs.properties().setProperty(GdxSettingsContract.TABLE_VIEW_KEY, "3d");
            prefs.properties().setProperty("trasera", "custom");
            var settings = new GdxGamePresentationSettings(prefs, ModMediaCatalog.discover(dir));
            assertEquals("custom", settings.cardBackDeck());
            var local = new TableSnapshot.PlayerSnapshot("local", 100, 0, 0, true,
                    false, false, false, 0, 0, 0, 0, false, false, TableSnapshot.Position.DEALER,
                    TableSnapshot.Decision.NONE, TableSnapshot.ActionKind.NONE, "", "", List.of(), 100, 0, false);
            var snapshot = new TableSnapshot(1, "local", TableSnapshot.Street.PREFLOP,
                    0, "", false, List.of(local), List.of());
            var table = new CoronaPokerGdxTable(120, new GdxTableViewState(snapshot),
                    command -> {}, () -> {}, new GdxGameLogSink(), prefs, null, settings);
            new Lwjgl3Application(new ApplicationAdapter() {
                private boolean changed;
                private long deadline;

                @Override public void create() {
                    long window = ((Lwjgl3Graphics) Gdx.graphics).getWindow().getWindowHandle();
                    assertEquals(GLFW.GLFW_FALSE, GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_VISIBLE));
                    table.create();
                    try {
                        Object riffle = field(table, "riffle");
                        assertNotNull(riffle);
                        assertEquals(0f, field(riffle, "meshTime"));
                        assertEquals(true, field(riffle, "meshPerspective"));
                        assertEquals(true, field(riffle, "shadowReady"));
                        assertNull(field(table, "liveShuffle"), "Loading must not start the presentation clock");
                        Object renderer = field(table, "perspectiveTable");
                        var planned = (int[]) field(table, "plannedLocalChips");
                        int[] built = new int[planned.length];
                        for (Object pile : (Object[]) field(renderer, "localPiles")) {
                            if (pile != null) built[(int) field(pile, "column")] += (int) field(pile, "count");
                        }
                        assertTrue(java.util.Arrays.stream(planned).sum() > 0);
                        assertArrayEquals(planned, built, "Each opening pile is built exactly once");
                        assertNotNull(field(field(renderer, "chipShell"), "layer"));
                        var boardShell = field(renderer, "boardShell");
                        assertNotNull(field(boardShell, "layer"));
                        assertEquals(3, ((Map<?, ?>) field(boardShell, "contours")).size());
                        assertEquals(false, field(renderer, "boardCardPass"));
                        assertNotNull(field(table, "handCardFadeLayer"));
                        assertEquals(false, field(table, "handCardFadeLayerActive"));
                        assertNull(field(table, "liveCommunityReveal"));
                        assertNull(field(table, "handCardCollection"));
                        assertNotNull(field(renderer, "backdrop"));
                        assertNull(field(renderer, "backdropFelt"), "Never reuse the warmup rack as a background");
                        assertEquals(0, org.lwjgl.opengl.GL11C.glGetInteger(org.lwjgl.opengl.GL30C.GL_FRAMEBUFFER_BINDING));
                        var backs = (Map<?, ?>) field(table, "liveCardBacks");
                        var primary = (Texture) field(table, "defaultCardBack");
                        assertNotNull(primary);
                        assertTrue(primary.getTextureData().useMipMaps());
                        assertFalse(backs.containsKey("goliat"));
                        assertEquals(GdxGamePresentationSettings.OFFICIAL_DECKS.size(), backs.size());
                        var selected = (Texture) backs.get("custom");
                        assertNotNull(selected, "The MOD back should be decoded with the deck, before rendering");
                        assertTrue(selected.getTextureData().useMipMaps());
                        assertTrue(org.lwjgl.opengl.GL11C.glIsTexture(selected.getTextureObjectHandle()));
                        for (String deck : GdxGamePresentationSettings.OFFICIAL_DECKS) {
                            if ("goliat".equals(deck)) continue;
                            var texture = (Texture) backs.get(deck);
                            assertNotNull(texture, deck);
                            assertTrue(texture.getTextureData().useMipMaps(), deck);
                            assertTrue(org.lwjgl.opengl.GL11C.glIsTexture(texture.getTextureObjectHandle()), deck);
                        }
                        assertTrue(((java.util.Set<?>) field(table, "failedDeckImages")).isEmpty());
                    } catch (ReflectiveOperationException error) {
                        throw new AssertionError(error);
                    }
                    table.acceptEvent(new TableVisualEvent.PreparationStatus(1,
                            TableVisualEvent.PreparationStatus.Phase.READY), new CompletableFuture<>());
                    deadline = System.nanoTime() + 15_000_000_000L;
                }

                @Override public void resize(int width, int height) {
                    table.resize(width, height);
                }

                @Override public void render() {
                    try {
                        assertTrue(System.nanoTime() < deadline, "The selected deck did not finish loading");
                        if (!changed) {
                            var select = CoronaPokerGdxTable.class.getDeclaredMethod("selectTableDeckOption", int.class);
                            select.setAccessible(true);
                            select.invoke(table, settings.availableDecks().indexOf("coronapoker"));
                            assertEquals("coronapoker", settings.deck());
                            changed = true;
                        }
                        table.render();
                        var cache = (Map<?, ?>) field(table, "liveCardFaces");
                        var faces = cache.entrySet().stream()
                                .filter(entry -> entry.getKey().toString().startsWith("coronapoker/hq/"))
                                .map(Map.Entry::getValue)
                                .toList();
                        if (faces.size() != GdxShuffleGeometry.CARDS) return;

                        var ready = new CompletableFuture<Void>();
                        table.acceptEvent(new TableVisualEvent.Shuffle(2, "coronapoker",
                                TableVisualEvent.Shuffle.Phase.START), ready);
                        ready.join();
                        table.render();
                        var order = (Texture[]) field(field(table, "liveShuffle"), "faceOrder");
                        assertEquals(faces.size(), order.length);
                        for (Texture texture : order) assertTrue(faces.contains(texture));
                        Gdx.app.exit();
                    } catch (Throwable error) {
                        failure.set(error);
                        Gdx.app.exit();
                    }
                }

                @Override public void dispose() {
                    table.dispose();
                }
            }, config);
        }
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
}
