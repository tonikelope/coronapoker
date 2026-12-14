/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.graphics.glutils.HdpiUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.ScreenUtils;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.tonikelope.coronapoker.core.PreferencesService;
import com.tonikelope.coronapoker.table.TableSnapshot;
import com.tonikelope.coronapoker.table.TableVisualEvent;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("certification")
final class GdxRebuyAmountGpuTest {

    @Test
    void rebuyInputAndCountdownPresentation(@TempDir Path dir) {
        var config = new Lwjgl3ApplicationConfiguration();
        config.setInitialVisible(false);
        config.setWindowedMode(960, 540);
        config.disableAudio(true);
        var failure = new AtomicReference<Throwable>();
        new Lwjgl3Application(new ApplicationAdapter() {
            @Override public void render() {
                if (Gdx.graphics.getDeltaTime() <= 0f) return;
                try {
                    verifyRebuyAmount();
                    verifyCountdownTextureHandoff();
                    verifyDelayedCountdown(dir, "2d");
                    verifyDelayedCountdown(dir, "3d");
                } catch (Throwable error) {
                    failure.set(error);
                } finally {
                    Gdx.app.exit();
                }
            }
        }, config);
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field result = CoronaPokerGdxTable.class.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static TableSnapshot.PlayerSnapshot player(String name) {
        return new TableSnapshot.PlayerSnapshot(name, 10d, 0d, 0d,
                true, false, false, false, -1, -1, 0, 0L, false,
                TableSnapshot.Position.NONE, "", "", List.of());
    }

    private static void delayDecoder(CoronaPokerGdxTable table, String name,
            CountDownLatch gate) throws Exception {
        Field slot = field(name);
        var original = (StreamingGifTextureAnimation) slot.get(table);
        original.dispose();
        slot.set(table, gatedGif(gate, "cinematics/misc/game_over.gif"));
    }

    private static void verifyDelayedCountdown(Path dir, String view) throws Exception {
        try (var prefs = new PreferencesService(dir.resolve(view + ".properties"))) {
            prefs.properties().setProperty("gdx_table_view", view);
            prefs.properties().setProperty("musica", "false");
            prefs.properties().setProperty("sonido_efectos", "false");
            var state = new GdxTableViewState(new TableSnapshot(1L, "local",
                    TableSnapshot.Street.RIVER, 0d, "", false,
                    List.of(player("local"), player("remote")), List.of()));
            var table = new CoronaPokerGdxTable(60, state, command -> {}, () -> {},
                    new GdxGameLogSink(), prefs, null, new GdxGamePresentationSettings(prefs));
            var gate = new CountDownLatch(1);
            try {
                table.create();
                table.resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
                if (view.equals("3d")) field("perspectiveTravel").setFloat(table, 1f);
                table.acceptEvent(new TableVisualEvent.PreparationStatus(1L,
                        TableVisualEvent.PreparationStatus.Phase.READY), new CompletableFuture<>());
                table.render();
                assertEquals(view.equals("3d"), field("perspectiveActive").getBoolean(table));
                verifyRecoveryFallback(table, gate);
                table.acceptEvent(new TableVisualEvent.RebuyDecision(2L, "remote",
                        TableVisualEvent.RebuyDecision.Phase.WAITING), new CompletableFuture<>());
                delayDecoder(table, "remoteRebuyAnimation", gate);
                table.render();
                var label = CoronaPokerGdxTable.class.getDeclaredMethod("lastActionLabelForSeat", int.class);
                label.setAccessible(true);
                String waiting = (String) label.invoke(table, 1);
                table.showDialog(GdxTableDialog.gameOverChoice(10, new GdxGameText("es"), true));
                table.render();
                delayDecoder(table, "gameOverAnimation", gate);
                table.render();
                // Sample only the black image panel, away from buttons and table art.
                int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
                byte[] panel = ScreenUtils.getFrameBufferPixels(w / 3, h / 2, w / 3, h / 6, false);
                int titlePixels = 0;
                for (int i = 0; i < panel.length; i += 4) {
                    if ((panel[i] & 255) > 160 && (panel[i + 1] & 255) < 70) titlePixels++;
                }
                assertTrue(titlePixels > 40, view + " local countdown is blank, remote label " + waiting);
                assertTrue(waiting.contains("("), view + " hidden countdown " + waiting);
                gate.countDown();
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (label.invoke(table, 1).toString().contains("(") && System.nanoTime() < deadline) {
                    table.render();
                    Thread.sleep(2L);
                }
                assertFalse(label.invoke(table, 1).toString().contains("("));
                assertNotNull(field("remoteRebuyFrame").get(table));
                // Failed decoders report completion too, but this player still has time to act.
                var slot = field("remoteRebuyAnimation");
                ((StreamingGifTextureAnimation) slot.get(table)).dispose();
                var broken = StreamingGifTextureAnimation.loadDeferred(() -> {
                    throw new java.io.IOException("Test failure before first frame");
                }, "broken.gif", 782);
                slot.set(table, broken);
                long timeout = System.nanoTime() + 5_000_000_000L;
                while (!broken.failed() && System.nanoTime() < timeout) Thread.sleep(2L);
                assertTrue(broken.failed());
                table.render();
                assertFalse(field("remoteRebuyAnimationZero").getBoolean(table));
                assertTrue(label.invoke(table, 1).toString().contains("("));
            } finally {
                gate.countDown();
                table.dispose();
            }
        }
    }

    private static void verifyRecoveryFallback(CoronaPokerGdxTable table, CountDownLatch gate)
            throws Exception {
        var dialog = GdxTableDialog.recovery(new GdxGameText("es"));
        var pending = gatedGif(gate, "cinematics/misc/recover.gif");
        field("recoveryAnimationDialog").set(table, dialog);
        field("recoveryAnimation").set(table, pending);
        field("recoveryAnimationStartedAtNanos").setLong(table, System.nanoTime() - 1_000_000_000L);
        try {
            var viewport = (Viewport) field("viewport").get(table);
            var draw = CoronaPokerGdxTable.class.getDeclaredMethod("drawRecoveryDialog",
                    GdxTableDialog.class, float.class, float.class);
            draw.setAccessible(true);
            ScreenUtils.clear(0, 0, 0, 1);
            draw.invoke(table, dialog, viewport.getWorldWidth(), viewport.getWorldHeight());
            int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
            byte[] panel = ScreenUtils.getFrameBufferPixels(w / 3, h / 2 - 30, w / 3, 60, false);
            int visible = 0;
            for (int i = 0; i < panel.length; i += 4) {
                if ((panel[i] & 255) > 160 && (panel[i + 1] & 255) > 120) visible++;
            }
            assertTrue(visible > 40, "Recovery is still blank after a second");
        } finally {
            pending.dispose();
            field("recoveryAnimation").set(table, null);
            field("recoveryAnimationDialog").set(table, null);
        }
    }

    private static StreamingGifTextureAnimation gatedGif(CountDownLatch gate, String asset) {
        return StreamingGifTextureAnimation.loadDeferred(() -> {
            try {
                gate.await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new java.io.IOException(stopped);
            }
            return new javax.imageio.stream.MemoryCacheImageInputStream(Gdx.files.internal(asset).read());
        }, asset, 782);
    }

    private static void verifyCountdownTextureHandoff() throws Exception {
        var gate = new CountDownLatch(1);
        var first = StreamingGifTextureAnimation.load("cinematics/misc/game_over.gif", 782);
        var next = gatedGif(gate, "cinematics/misc/game_over_zero.gif");
        try {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (first.frameAt(0f) == null && !first.failed() && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
            var image = first.frameAt(0f);
            org.junit.jupiter.api.Assertions.assertNotNull(image);
            int handle = image.getTextureObjectHandle();
            next.takeDisplayFrom(first);
            first.dispose();
            assertTrue(org.lwjgl.opengl.GL11.glIsTexture(handle));
            for (int i = 0; i < 10; i++) {
                assertEquals(image, next.frameAt(i / 240f));
                assertEquals(Float.POSITIVE_INFINITY, next.finalDurationSeconds());
            }
            gate.countDown();
            while (!next.playbackComplete(60f) && System.nanoTime() < deadline) {
                next.frameAt(60f);
                Thread.sleep(1);
            }
            assertFalse(next.failed());
            assertTrue(next.playbackComplete(60f));
            assertEquals(handle, next.frameAt(60f).getTextureObjectHandle());
            next.dispose();
            assertFalse(org.lwjgl.opengl.GL11.glIsTexture(handle));
        } finally {
            gate.countDown();
            first.dispose();
            next.dispose();
        }
    }

    private static void verifyRebuyAmount() throws ReflectiveOperationException {
        var table = GdxFinalSummaryNoticeTest.table();
        try {
            table.create();
            table.resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
            var field = CoronaPokerGdxTable.class.getDeclaredField("dialogAmountEdit");
            field.setAccessible(true);
            var edit = (GdxTextEditState) field.get(table);
            var viewportField = CoronaPokerGdxTable.class.getDeclaredField("viewport");
            viewportField.setAccessible(true);
            var viewport = (Viewport) viewportField.get(table);
            var dialog = new GdxTableDialog("REBUY", "", 820, 0, false,
                    "CANCEL", 0.01d, 10d, 10d);
            dialog.useRebuyChipDenomination(10);
            table.showDialog(dialog);
            var input = table.inputProcessor();

            table.render();
            int firstBorder = rebuyTopBorder(viewport);
            table.render();
            assertEquals(firstBorder, rebuyTopBorder(viewport),
                    "the panel must stay in place after it first appears");
            assertEquals(0, edit.caret(dialog.amountText()));
            assertFalse(edit.hasSelection(dialog.amountText()));
            input.keyDown(Input.Keys.LEFT);
            input.keyUp(Input.Keys.LEFT);
            assertTrue(input.keyTyped('|'));
            assertTrue(input.keyTyped('5'));
            assertEquals("10", dialog.amountText());
            assertEquals(0, edit.caret(dialog.amountText()));
            input.keyDown(Input.Keys.TAB);
            input.keyUp(Input.Keys.TAB);
            assertTrue(edit.hasSelection(dialog.amountText()));

            for (char character : "5,70".toCharArray()) {
                assertTrue(input.keyTyped(character));
            }
            assertEquals("5,70", dialog.amountText());
            assertEquals(5.70d, dialog.amount());
            assertEquals(4, edit.caret(dialog.amountText()));
            input.keyDown(Input.Keys.LEFT);
            input.keyUp(Input.Keys.LEFT);
            assertEquals(3, edit.caret(dialog.amountText()));
            table.render();

            assertTrue(table.resolveActiveDialogChoice(true));
            table.advanceDialogState();
            var reopened = new GdxTableDialog("REBUY", "", 820, 0, false,
                    "CANCEL", 0.01d, 10d, 10d);
            reopened.useRebuyChipDenomination(10);
            table.showDialog(reopened);
            assertEquals(0, edit.caret(reopened.amountText()));
            input.keyDown(Input.Keys.TAB);
            input.keyUp(Input.Keys.TAB);
            for (char character : "1.99".toCharArray()) {
                assertTrue(input.keyTyped(character));
            }
            assertFalse(table.resolveActiveDialogChoice(true));
            assertFalse(reopened.complete());
            table.render();
            assertEquals(firstBorder, rebuyTopBorder(viewport),
                    "the validation hint must not move the reopened panel");
            input.keyDown(Input.Keys.TAB);
            input.keyUp(Input.Keys.TAB);
            input.keyDown(Input.Keys.TAB);
            input.keyUp(Input.Keys.TAB);
            for (char character : "5.70".toCharArray()) {
                assertTrue(input.keyTyped(character));
            }
            assertTrue(input.keyTyped('\u00b7'));
            assertEquals("5.70", reopened.amountText());
            assertEquals(5.70d, reopened.amount());
            assertTrue(table.resolveActiveDialogChoice(true));
        } finally {
            table.dispose();
        }
    }
    private static int rebuyTopBorder(Viewport viewport) {
        Vector2 top = viewport.project(new Vector2(viewport.getWorldWidth() / 2f,
                (viewport.getWorldHeight() + GdxTableDialogLayout.REBUY_HEIGHT) / 2f));
        int x = HdpiUtils.toBackBufferX(Math.round(top.x));
        int y = HdpiUtils.toBackBufferY(Math.round(top.y)) - 4;
        byte[] pixels = ScreenUtils.getFrameBufferPixels(x - 12, y, 24, 9, false);
        StringBuilder samples = new StringBuilder();
        for (int row = 8; row >= 0; row--) {
            for (int column = 0; column < 24; column++) {
                int i = 4 * (row * 24 + column);
                int red = pixels[i] & 255;
                int green = pixels[i + 1] & 255;
                int blue = pixels[i + 2] & 255;
                if (column == 12) samples.append(red).append('/').append(green)
                        .append('/').append(blue).append(' ');
                if (red >= 100 && green >= 75 && green - blue >= 20) return y + row;
            }
        }
        throw new AssertionError("Gold rebuy border missing at " + x + "," + y + ": " + samples);
    }

}
