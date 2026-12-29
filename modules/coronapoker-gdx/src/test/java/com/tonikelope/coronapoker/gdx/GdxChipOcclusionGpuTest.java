package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.utils.ScreenUtils;
import com.tonikelope.coronapoker.core.PreferencesService;
import com.tonikelope.coronapoker.core.media.ModMediaCatalog;
import com.tonikelope.coronapoker.table.TableSnapshot;
import com.tonikelope.coronapoker.table.TableVisualEvent;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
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
class GdxChipOcclusionGpuTest {
    private static final int W = 640, H = 400;
    private static final float D = 39f, THICKNESS = GdxTableChipRack.thickness(D);
    private static final Color PREVIEW_GOLD = new Color(0xffad20ff);

    @Test void stackedAndFlyingChipsOnTheProductionRenderer(@TempDir Path dir) {
        var config = new Lwjgl3ApplicationConfiguration();
        config.setInitialVisible(false);
        config.disableAudio(true);
        config.setWindowedMode(W, H);
        var error = new AtomicReference<Throwable>();
        new Lwjgl3Application(new ApplicationAdapter() {
            @Override public void render() {
                // In create() the backend has not advanced its frame clock, so
                // the table cannot move its camera into the selected 3D view.
                if (Gdx.graphics.getDeltaTime() <= 0f) return;
                try {
                    long window = ((Lwjgl3Graphics) Gdx.graphics).getWindow().getWindowHandle();
                    assertEquals(GLFW.GLFW_FALSE, GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_VISIBLE));
                    for (int samples : new int[]{0, 4}) verify(samples);
                    verifyAllIns(dir);
                    verifyLandingAudio(dir, "2d", "madera", "misc/chip_drop_wood.wav");
                    verifyLandingAudio(dir, "3d", "verde", "misc/chip_drop_felt.wav");
                } catch (Throwable t) { error.set(t); }
                finally { Gdx.app.exit(); }
            }
        }, config);
        if (error.get() != null) throw new AssertionError(error.get());
    }

    private static void verifyLandingAudio(Path dir, String view, String material, String surfaceCue)
            throws Exception {
        try (var prefs = new PreferencesService(dir.resolve("impact-" + view + ".properties"))) {
            var properties = prefs.properties();
            properties.setProperty("gdx_table_view", view);
            properties.setProperty("color_tapete", material);
            properties.setProperty("musica", "false");
            properties.setProperty("sonido_efectos", "true");
            properties.setProperty("sonido_apostar", "true");
            properties.setProperty("animacion_apuestas", "true");
            var presentation = new GdxGamePresentationSettings(prefs, ModMediaCatalog.discover(dir));
            var snapshot = new TableSnapshot(1L, "local", TableSnapshot.Street.PREFLOP, 0d, "", false,
                    List.of(player("local", TableSnapshot.Position.DEALER),
                            player("left", TableSnapshot.Position.SMALL_BLIND),
                            player("right", TableSnapshot.Position.BIG_BLIND)), List.of());
            var table = new CoronaPokerGdxTable(60, new GdxTableViewState(snapshot),
                    command -> {}, () -> {}, new GdxGameLogSink(), prefs, null, presentation);
            try {
                table.create();
                table.resize(W, H);
                table.render();
                assertEquals("3d".equals(view), field(table, "perspectiveActive"));
                assertEquals(material, field(table, "loadedFelt"));
                var denomination = CoronaPokerGdxTable.class.getDeclaredField("visualChipSmallBlind");
                denomination.setAccessible(true);
                denomination.setDouble(table, .10d);
                ((GdxAudioControl) field(table, "audioControl")).setEnabled(true, false);

                List<String> heard = new ArrayList<>();
                List<Float> gains = new ArrayList<>();
                @SuppressWarnings("unchecked")
                var cues = (Map<String, Sound>) field(table, "liveAudioCueSounds");
                assertEquals(11, new HashSet<>(GdxChipLandingAudio.SAMPLES).size());
                for (String sample : GdxChipLandingAudio.SAMPLES) assertNotNull(cues.get(sample), sample);
                String collision = "misc/chip_stack_mix.wav";
                String group = "misc/chip_stack_group.wav";
                for (String cue : List.of("misc/chip_drop_wood.wav", "misc/chip_drop_felt.wav", collision, group)) {
                    cues.put(cue, recordedSound(heard, gains, cue));
                }

                table.acceptEvent(new TableVisualEvent.PreparationStatus(1,
                        TableVisualEvent.PreparationStatus.Phase.READY), new CompletableFuture<>());
                sendBetAndLand(table, 2, .10d, .10d);
                assertEquals(List.of(surfaceCue), heard, "first chip onto an empty pot");
                sendBetAndLand(table, 3, .10d, .20d);
                assertEquals(List.of(surfaceCue, collision), heard, "chip on the first pile");
                sendBetAndLand(table, 4, .20d, .40d);
                assertEquals(List.of(surfaceCue, collision, surfaceCue), heard,
                        "another denomination lands beside the existing pile");
                heard.clear();
                sendChipAction(table, 5, "left", TableVisualEvent.PlayerAction.ActionKind.CALL, .10d, .50d);
                sendChipAction(table, 6, "right", TableVisualEvent.PlayerAction.ActionKind.BET, .50d, .50d);
                landBets(table);
                assertEquals(List.of(surfaceCue, collision), heard,
                        "one wave contains a surface hit and the same collision as an isolated bet");
                heard.clear();
                gains.clear();
                sendChipAction(table, 7, "left", TableVisualEvent.PlayerAction.ActionKind.BET, .40d, .90d);
                var actions = (List<?>) field(table, "liveActionChips");
                int chips = ((List<?>) field(actions.get(0), "chips")).size();
                assertTrue(chips >= 2, "exercise a single payment made with several chips");
                landBets(table);
                assertEquals(1L, heard.stream().filter(group::equals).count(),
                        "one pile sample for the entire multi-chip payment");
                assertFalse(heard.contains(collision), "the single-chip collision must not repeat");
                assertTrue(heard.size() <= 2, "one frame can play the surface hit and the grouped sound");
                float effectsVolume = (float) field(table, "effectsVolume");
                assertEquals(.24f * effectsVolume, gains.get(heard.indexOf(group)), 0.0001f);
                verifyOpeningAudio(table, cues);
            } finally {
                table.dispose();
            }
        }
    }

    private static void verifyOpeningAudio(CoronaPokerGdxTable table, Map<String, Sound> cues)
            throws Exception {
        var sample = CoronaPokerGdxTable.class.getDeclaredField("balanceCountSound");
        sample.setAccessible(true);
        var original = sample.get(table);
        var calls = new java.util.ArrayList<String>();
        sample.set(table, Proxy.newProxyInstance(Sound.class.getClassLoader(),
                new Class<?>[]{Sound.class}, (proxy, method, args) -> {
                    if (method.getName().equals("play")) calls.add("play");
                    if (method.getName().equals("stop")) calls.add("stop-" + args[0]);
                    return method.getReturnType() == long.class ? 17L : null;
                }));
        try {
            var barrier = new CompletableFuture<Void>();
            table.acceptEvent(new TableVisualEvent.InitialStackFill(8,
                    List.of(new TableVisualEvent.ChipTransfer("local", 2.37, 2.37, 0, 0)),
                    1000, "misc/balance_count.wav"), barrier);
            assertEquals(List.of("play"), calls);
            assertTrue(!cues.containsKey("misc/balance_count.wav"));
            var frame = CoronaPokerGdxTable.class.getDeclaredField("renderFrameNanos");
            frame.setAccessible(true);
            frame.setLong(table, System.nanoTime() + 2_000_000_000L);
            var update = CoronaPokerGdxTable.class.getDeclaredMethod("updateLiveInitialStackFill");
            update.setAccessible(true);
            update.invoke(table);
            assertEquals(List.of("play", "stop-17"), calls);
            assertTrue(barrier.isDone() && !barrier.isCompletedExceptionally());
        } finally {
            sample.set(table, original);
        }
    }

    private static Sound recordedSound(List<String> heard, List<Float> gains, String cue) {
        return (Sound) Proxy.newProxyInstance(Sound.class.getClassLoader(),
                new Class<?>[]{Sound.class}, (proxy, method, args) -> {
                    if (method.getName().equals("play")) {
                        heard.add(cue);
                        assertEquals(0f, (Float) args[2], "chip impacts are always centered");
                        gains.add((Float) args[0]);
                        if (!cue.equals("misc/chip_stack_group.wav")) {
                            assertEquals(1f, (Float) args[1], "isolated contacts keep their original pitch");
                        }
                    }
                    return method.getReturnType() == long.class ? 0L : null;
                });
    }

    private static void sendBetAndLand(CoronaPokerGdxTable table, int sequence,
            double contribution, double total) throws Exception {
        sendChipAction(table, sequence, "left", TableVisualEvent.PlayerAction.ActionKind.BET, contribution, total);
        landBets(table);
    }

    private static void sendChipAction(CoronaPokerGdxTable table, int sequence,
            String nickname, TableVisualEvent.PlayerAction.ActionKind kind, double contribution, double total) {
        var barrier = new CompletableFuture<Void>();
        table.acceptEvent(new TableVisualEvent.PlayerAction(sequence, nickname,
                kind, kind.name(), contribution, contribution,
                2.37d - total, total, total), barrier);
        assertTrue(barrier.isDone());
    }

    private static void landBets(CoronaPokerGdxTable table) throws Exception {
        var actions = (List<?>) field(table, "liveActionChips");
        long start = (long) field(actions.get(actions.size() - 1), "startedAtNanos");
        table.render();
        var frame = CoronaPokerGdxTable.class.getDeclaredField("renderFrameNanos");
        frame.setAccessible(true);
        frame.setLong(table, start + 2_000_000_000L);
        var update = CoronaPokerGdxTable.class.getDeclaredMethod("updateLiveActionChip");
        update.setAccessible(true);
        update.invoke(table);
        assertTrue(actions.isEmpty());
    }

    private static void verifyAllIns(Path dir) throws Exception {
        var prefs = new PreferencesService(dir.resolve("table.properties"));
        for (String key : List.of("musica", "sonido_efectos", "sonido_ascensor")) {
            prefs.properties().setProperty(key, "false");
        }
        prefs.properties().setProperty("gdx_table_view", "3d");
        prefs.properties().setProperty("animacion_destape", "false");
        prefs.properties().setProperty("animacion_reparto", "false");
        var players = List.of(player("local", TableSnapshot.Position.DEALER),
                player("left", TableSnapshot.Position.SMALL_BLIND), player("right", TableSnapshot.Position.BIG_BLIND));
        var snapshot = new TableSnapshot(1L, "local", TableSnapshot.Street.PREFLOP, 0d, "", false,
                players, List.of());
        var table = new CoronaPokerGdxTable(60, new GdxTableViewState(snapshot),
                command -> {}, () -> {}, new GdxGameLogSink(), prefs);
        try {
            table.create();
            table.resize(W, H);
            table.render();
            assertEquals(true, field(table, "perspectiveActive"));
            for (var pair : List.of("playerNameFont actionFont", "playerNameFont settingsNumericFont",
                    "stackFont settingsBodyFont", "finalButtonFont settingsActionFont",
                    "mediumUiFont finalDetailFont", "settingsSmallFont finalCardFont")) {
                var roles = pair.split(" ");
                var owner = (com.badlogic.gdx.graphics.g2d.BitmapFont) field(table, roles[0]);
                var view = (com.badlogic.gdx.graphics.g2d.BitmapFont) field(table, roles[1]);
                assertTrue(owner.getData() != view.getData() && owner.getCache() != view.getCache());
                assertTrue(owner.getRegion().getTexture() == view.getRegion().getTexture());
                assertTrue(owner.ownsTexture() && !view.ownsTexture());
                assertEquals(new com.badlogic.gdx.graphics.g2d.GlyphLayout(owner, "ALL-IN 123").width,
                        new com.badlogic.gdx.graphics.g2d.GlyphLayout(view, "ALL-IN 123").width);
            }
            long seq = 1;
            table.acceptEvent(new TableVisualEvent.PreparationStatus(seq,
                    TableVisualEvent.PreparationStatus.Phase.READY), new CompletableFuture<>());
            for (var player : players) {
                var barrier = new CompletableFuture<Void>();
                table.acceptEvent(new TableVisualEvent.PlayerAction(++seq, player.nickname(),
                        TableVisualEvent.PlayerAction.ActionKind.ALL_IN, "ALL-IN", 2.37, 2.37, 0, 2.37, 2.37), barrier);
                assertTrue(barrier.isDone());
            }
            var owners = new IdentityHashMap<Object, String>();
            var actions = (List<?>) field(table, "liveActionChips");
            assertEquals(3, actions.size());
            for (Object action : actions) {
                String name = ((TableVisualEvent.PlayerAction) field(action, "event")).nickname();
                for (Object chip : (List<?>) field(action, "chips")) owners.put(chip, name);
            }
            var seen = new HashSet<String>();
            int peak = 0;
            long deadline = System.nanoTime() + 15_000_000_000L;
            do {
                table.render();
                int count = (int) field(table, "activeTableChipMoves");
                float scale = D / (float) field(table, "tableChipDiameter");
                var moves = (List<?>) field(table, "tableChipMoves");
                var solids = new ArrayList<GdxChipContactsTest.Solid>();
                for (int i = 0; i < count; i++) {
                    Object move = moves.get(i);
                    if (field(move, "from") == null) continue;
                    var pose = (GdxTableChipFlight.Pose) field(move, "pose");
                    var scaled = GdxChipContactsTest.flat(pose.x * scale, pose.y * scale, pose.height * scale);
                    scaled.tumbling = pose.tumbling;
                    scaled.tumbleAngle = pose.tumbleAngle;
                    scaled.axisX = pose.axisX;
                    scaled.axisZ = pose.axisZ;
                    scaled.pitch = pose.pitch;
                    scaled.roll = pose.roll;
                    var current = GdxChipContactsTest.solid(scaled);
                    for (var other : solids) assertTrue(GdxChipContactsTest.separated(current, other));
                    solids.add(current);
                    seen.add(owners.get(field(move, "landingChip")));
                }
                peak = Math.max(peak, solids.size());
            } while (!actions.isEmpty() && System.nanoTime() < deadline);
            assertTrue(actions.isEmpty(), "All three flights must finish");
            assertEquals(java.util.Set.of("local", "left", "right"), seen);
            assertTrue(peak >= 3, "All-in should exercise concurrent airborne meshes");
            var inventory = (GdxPotChipInventory) field(table, "livePotChips");
            assertEquals(711L, CoronaPokerGdxTable.visualChipAmountMinor(inventory.snapshot()));
            System.out.println("Three all-ins settled, peak concurrent flying chips: " + peak);
            verifyRunItTwicePot(table, seq);
        } finally { table.dispose(); }
    }

    private static void verifyRunItTwicePot(CoronaPokerGdxTable table, long seq)
            throws Exception {
        table.acceptEvent(new TableVisualEvent.RevealCommunityCards(++seq, 0, List.of(
                communityCard("2_C"), communityCard("3_D"), communityCard("4_P"))),
                new CompletableFuture<>());
        table.acceptEvent(new TableVisualEvent.RevealCommunityCards(++seq, 3,
                List.of(communityCard("5_C"))), new CompletableFuture<>());
        table.acceptEvent(new TableVisualEvent.RevealCommunityCards(++seq, 4,
                List.of(communityCard("6_D"))), new CompletableFuture<>());
        int[] before = ((int[]) field(table, "perspectivePotLevels")).clone();
        table.acceptEvent(new TableVisualEvent.RunItTwiceBoard(++seq,
                TableVisualEvent.RunItTwiceBoard.Side.A, "POT-A:", 3.55, List.of()),
                new CompletableFuture<>());
        table.render();
        assertEquals(711L, visiblePotAmount(table));
        assertTrue(Arrays.stream((int[]) field(table, "perspectivePotLevels")).sum()
                >= Arrays.stream(before).sum(), "Announcing A keeps the whole rack on the felt");

        // The uncalled side pot is entirely returned on A. That payout can
        // exceed the nominal half even though B still owns its contested share.
        var firstPayout = new CompletableFuture<Void>();
        table.acceptEvent(new TableVisualEvent.PayoutBatch(++seq, List.of(
                new TableVisualEvent.PayoutBatch.Transfer("local", 2d, 0.45d, 2d),
                new TableVisualEvent.PayoutBatch.Transfer("left", 2d, 0d, 2d)),
                0d, 3.11d), firstPayout);
        assertFalse(firstPayout.isDone());
        renderPayout(table, firstPayout, 311L);
        assertEquals(311L, visiblePotAmount(table));
        var text = (GdxGameText) field(table, "gameText");
        var expectedSideB = CoronaPokerGdxTable.communityPotText(text,
                text.translate("runittwice.pot_label_full", text.translate("runittwice.pot_label_b")), 3.55d);
        assertEquals(expectedSideB, field(table, "potText"));
        int[] afterA = ((int[]) field(table, "perspectivePotLevels")).clone();
        assertTrue(Arrays.stream(afterA).sum() > 0);

        var rewind = new CompletableFuture<Void>();
        table.acceptEvent(new TableVisualEvent.RunItTwiceBoard(++seq,
                TableVisualEvent.RunItTwiceBoard.Side.B, "POT-B:", 3.55, List.of(3, 4)),
                rewind);
        assertFalse(rewind.isDone());
        var collection = (GdxHandCardCollection) field(table, "handCardCollection");
        assertFalse(collection.wholeHand);
        assertEquals(List.of(3, 4), collection.board.stream()
                .map(GdxHandCardCollection.BoardCard::slot).toList());
        var projection = (GdxTableViewState) field(table, "liveState");
        assertEquals(List.of("2_C", "3_D", "4_P"), projection.snapshot().communityCards()
                .subList(0, 3).stream().map(TableSnapshot.CardSnapshot::code).toList());
        renderPayout(table, rewind, 311L);
        assertEquals(false, field(table, "handCardsCollected"));
        assertEquals(311L, visiblePotAmount(table));
        assertArrayEquals(afterA, (int[]) field(table, "perspectivePotLevels"));

        var secondPayout = new CompletableFuture<Void>();
        table.acceptEvent(new TableVisualEvent.PayoutBatch(++seq, List.of(
                new TableVisualEvent.PayoutBatch.Transfer("right", 3.1d, 0d, 3.1d)),
                0d, 0d), secondPayout);
        renderPayout(table, secondPayout, 1L);
        assertEquals(1L, visiblePotAmount(table), "The odd chip stays on the felt");
        assertEquals("", ((CoronaPokerGdxTable.PotPanelText) field(table, "potText")).amount());
    }

    private static TableSnapshot.CardSnapshot communityCard(String code) {
        return new TableSnapshot.CardSnapshot(code, true, false);
    }

    private static void renderPayout(CoronaPokerGdxTable table,
            CompletableFuture<Void> barrier, long minimumStanding) throws Exception {
        long deadline = System.nanoTime() + 15_000_000_000L;
        int[] reserved = null;
        var slots = new IdentityHashMap<Object, Integer>();
        do {
            table.render();
            if (field(table, "livePayout") != null) {
                // These players have no buy-in in their snapshot. Their
                // changing counters must never rebuild the physical rack.
                int[] planned = (int[]) field(table, "plannedLocalChips");
                if (reserved == null) reserved = planned.clone();
                assertArrayEquals(reserved, planned);
                int count = (int) field(table, "activeTableChipMoves");
                var moves = (List<?>) field(table, "tableChipMoves");
                for (int i = 0; i < count; i++) {
                    var move = moves.get(i);
                    if (field(move, "from") == null) continue;
                    Object chip = field(move, "landingChip");
                    int slot = (int) field(move, "destinationSlot");
                    Integer prior = slots.put(chip, slot);
                    if (prior != null) assertEquals(prior.intValue(), slot);
                }
            }
            assertTrue(visiblePotAmount(table) >= minimumStanding);
            assertTrue(Arrays.stream((int[]) field(table, "perspectivePotLevels")).sum() > 0);
        } while (!barrier.isDone() && System.nanoTime() < deadline);
        assertTrue(barrier.isDone(), "The payout animation must finish");
        barrier.join();
    }

    @SuppressWarnings("unchecked")
    private static long visiblePotAmount(CoronaPokerGdxTable table)
            throws ReflectiveOperationException {
        var livePot = CoronaPokerGdxTable.class.getDeclaredMethod("livePot");
        livePot.setAccessible(true);
        var visible = CoronaPokerGdxTable.class.getDeclaredMethod("displayedPotVisualChips", double.class);
        visible.setAccessible(true);
        return CoronaPokerGdxTable.visualChipAmountMinor(
                (List<CoronaPokerGdxTable.VisualChipSpec>) visible.invoke(table, livePot.invoke(table)));
    }

    private static TableSnapshot.PlayerSnapshot player(String name, TableSnapshot.Position position) {
        return new TableSnapshot.PlayerSnapshot(name, 2.37, 0d, 0d,
                true, false, false, false, -2, -2, 0, 0L, false, position, "", "", List.of());
    }

    private static Object field(Object object, String name) throws ReflectiveOperationException {
        var field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static void verifyLogoPlacement(GdxPerspectiveTable renderer, SpriteBatch batch,
            Texture felt, Texture logo) {
        renderer.drawBackdrop(batch, felt, logo, false, 64f, false, W, H, 1f);
        byte[] image = ScreenUtils.getFrameBufferPixels(0, 0, W, H, false);
        int pixels = 0;
        for (int i = 0; i < image.length; i += 4) {
            if ((image[i + 1] & 255) < 150) continue;
            int x = i / 4 % W, y = i / 4 / W;
            assertTrue(x > .15f * W && x < .29f * W && y > .49f * H && y < .61f * H,
                    "The print must fit between the side seats and the community cards");
            assertTrue((image[i] & 255) < 10, "The material must not bleed through opaque ink");
            pixels++;
        }
        assertTrue(pixels > 500 && pixels < W * H / 20, "One visible decal");
        // Opaque green ink on a red table. The first moving frame must still
        // match the flat artwork, before the table lighting takes over.
        int lastGreen = 255;
        for (float progress : new float[]{.0001f, .25f, .5f, .75f, .9999f, 1f}) {
            renderer.moveCamera(progress);
            ScreenUtils.clear(Color.RED);
            renderer.drawBackdrop(batch, felt, logo, false, 64f, false, W, H, progress);
            byte[] sample = ScreenUtils.getFrameBufferPixels(Math.round(.22f * W), Math.round(.55f * H), 1, 1, false);
            int green = sample[1] & 255;
            assertTrue(green <= lastGreen + 1 && lastGreen - green <= 12, "Sudden change at " + progress);
            if (progress < .001f) assertTrue(green >= 254);
            lastGreen = green;
        }
        assertTrue(lastGreen < 240 && lastGreen > 190);
        renderer.moveCamera(.5f);
        ScreenUtils.clear(Color.RED);
        renderer.drawBackdrop(batch, felt, logo, false, 64f, true, W, H, .5f);
        byte[] transition = ScreenUtils.getFrameBufferPixels(0, 0, W, H, false);
        int middle = 4 * (Math.round(.55f * H) * W + Math.round(.22f * W));
        int dyed = transition[middle] & 255;
        assertTrue((transition[middle + 1] & 255) > 180 && dyed > 15 && dyed < 40,
                "The moving print stays legible while the two backgrounds crossfade");
        renderer.moveCamera(1f);
        renderer.drawBackdrop(batch, felt, felt, false, 64f, true, W, H, 1f);
        byte[] plain = ScreenUtils.getFrameBufferPixels(0, 0, W, H, false);
        for (int i = 1; i < plain.length; i += 4) {
            assertTrue((plain[i] & 255) < 150, "A replaced decal must leave no stale pixels");
        }
    }

    private static void verifyRackBatch(SpriteBatch batch) {
        if (!org.lwjgl.opengl.GL.getCapabilities().OpenGL30) return;
        GdxRackBatch rack = GdxRackBatch.create();
        assertNotNull(rack);
        Texture[] images = new Texture[19]; // Force slot reuse halfway through a stack.
        try {
            for (int i = 0; i < images.length; i++) {
                var pixels = new Pixmap((i % 2 + 1) * 8, 8, Pixmap.Format.RGBA8888);
                try {
                    for (int row = 0; row < pixels.getHeight(); row++) {
                        pixels.setColor(i / 18f, row / 7f, (i * 7 % 19) / 18f, .8f);
                        pixels.drawLine(0, row, pixels.getWidth() - 1, row);
                    }
                    images[i] = new Texture(pixels);
                } finally {
                    pixels.dispose();
                }
            }
            byte[] baseline = rackPixels(batch, images, null);
            int calls = batch.renderCalls;
            byte[] grouped = rackPixels(batch, images, rack);
            assertTrue(batch.renderCalls < calls);
            assertArrayEquals(baseline, grouped, "Stack order, opacity and cropped edges");
            assertEquals(org.lwjgl.opengl.GL13.GL_TEXTURE0,
                    org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE));
        } finally {
            for (Texture image : images) if (image != null) image.dispose();
            rack.dispose();
        }
    }

    private static byte[] rackPixels(SpriteBatch batch, Texture[] images, GdxRackBatch rack) {
        ScreenUtils.clear(Color.BLACK);
        batch.begin();
        for (int i = 0; i < 96; i++) {
            Texture image = images[i % images.length];
            float x = 35f + (i / 12) * 58f, y = 16f + (i % 12) * 7.25f;
            float w = 27.3f + i % 9, h = 12.2f + i % 7, alpha = (i % 11 + 1) / 11f;
            int rows = i % image.getHeight() + 1;
            if (rack == null) {
                batch.setColor(1f, 1f, 1f, alpha);
                batch.draw(image, x, y, w, h, 0, 0, image.getWidth(), rows, false, false);
            } else {
                rack.submit(batch, image, x, y, w, h, rows * (1f / image.getHeight()), alpha);
            }
        }
        if (rack != null) rack.end(batch);
        batch.setColor(Color.WHITE);
        batch.end();
        return ScreenUtils.getFrameBufferPixels(0, 0, W, H, false);
    }

    private static void verify(int samples) {
        var renderer = new GdxPerspectiveTable(samples);
        var batch = new SpriteBatch();
        Texture red = texture(Color.RED), green = texture(Color.GREEN);
        Texture yellow = texture(new Color(0xe2a72fff));
        Texture[] faces = {green, red, red, red};
        try {
            renderer.layout(W, H, H * .5f);
            verifyRackBatch(batch);
            Texture print = texture(Color.GREEN, 16);
            try {
                verifyLogoPlacement(renderer, batch, red, print);
            } finally {
                print.dispose();
            }
            renderer.prepareOpeningFlights(faces, D, 120, false);
            renderer.prepareOpeningFlights(faces, D, 120, true);
            verifyOverlappingShadows(renderer, faces);
            verifyStackPreview(renderer, green);
            verifyPreviewBrightnessFollowsHud(renderer, yellow);
            byte[] singles = flightGrid(renderer, faces, 1);
            assertArrayEquals(singles, flightGrid(renderer, faces, 63),
                    "Every transform must survive batching across multiple pages of the same denomination");
            for (boolean pot : new boolean[]{true, false}) {
                for (boolean front : new boolean[]{false, true}) {
                    byte[] rack = capture(renderer, faces, pot, front, true, false);
                    byte[] flight = capture(renderer, faces, pot, front, false, true);
                    byte[] combined = capture(renderer, faces, pot, front, true, true);
                    int overlap = 0, correct = 0;
                    for (int i = 0; i < rack.length; i += 4) {
                        if (!dominant(rack, i, 0) || !dominant(flight, i, 1)) continue;
                        overlap++;
                        if (dominant(combined, i, front ? 1 : 0)) correct++;
                    }
                    assertTrue(overlap > 120, "Missing overlapping silhouettes: " + overlap);
                    assertTrue(correct >= overlap * .95, "Wrong depth at " + (overlap - correct)
                            + " of " + overlap + " pixels, front=" + front + ", pot=" + pot + ", samples=" + samples);
                }
            }
        } finally {
            renderer.dispose();
            red.dispose();
            green.dispose();
            yellow.dispose();
            batch.dispose();
        }
    }

    private static void verifyOverlappingShadows(GdxPerspectiveTable renderer, Texture[] faces) {
        byte[] strong = captureShadows(renderer, faces, .2f);
        byte[] faint = captureShadows(renderer, faces, .94f);
        assertFalse(java.util.Arrays.equals(strong, faint), "Test shadows must have different coverage values");
        assertArrayEquals(faint, captureShadows(renderer, faces, .2f, .94f),
                "The later shadow must replace the first at equal depth");
        assertArrayEquals(strong, captureShadows(renderer, faces, .94f, .2f));
        float[] dense = new float[160];
        java.util.Arrays.fill(dense, .2f);
        dense[dense.length - 1] = .94f;
        assertArrayEquals(faint, captureShadows(renderer, faces, dense),
                "Tiling a dense burst must preserve the winning shadow across tile edges");
    }

    private static byte[] captureShadows(GdxPerspectiveTable renderer, Texture[] faces, float... progress) {
        ScreenUtils.clear(Color.WHITE);
        renderer.beginChipRack();
        var pose = GdxChipContactsTest.flat(W * .5f, H * .5f, D * .6f);
        for (float value : progress) renderer.addFlyingChipShadow(pose, D, value, THICKNESS);
        renderer.drawChipRack(faces, 1f, false, false);
        return ScreenUtils.getFrameBufferPixels(0, 0, W, H, false);
    }

    private static void verifyStackPreview(GdxPerspectiveTable renderer, Texture green) {
        float x = W * .5f, y = H * .5f, diameter = 85f, thickness = 12f;
        Texture[] faces = {green, green, green, green};
        long ms = 1_000_000L;
        byte[] original = captureStackPreview(renderer, faces, x, y, diameter, thickness, 0, 1f, 0);
        byte[] start = captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, 1f, 10 * ms);
        byte[] rising = captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, 1f, 90 * ms);
        byte[] peak = captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, 1f, 170 * ms);
        byte[] minimum = captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, 0f, 170 * ms);
        assertArrayEquals(original, start, "A new selection starts from the original colour");
        assertArrayEquals(original, minimum, "The pulse returns to the original chip colour");

        var top = renderer.chipPointToScreen(x, y, 3 * thickness).cpy();
        var upperRim = renderer.chipPointToScreen(x, y - diameter / 2f, 2.5f * thickness).cpy();
        var middleRim = renderer.chipPointToScreen(x, y - diameter / 2f, 1.5f * thickness).cpy();
        var bottomRim = renderer.chipPointToScreen(x, y - diameter / 2f, .5f * thickness).cpy();
        for (var point : List.of(top, upperRim, middleRim)) {
            int index = (Math.round(point.y) * W + Math.round(point.x)) * 4;
            assertTrue((peak[index] & 255) > (original[index] & 255) + 50,
                    "The selected chip face and both adjoining rims should pulse: " + point);
            assertTrue((rising[index] & 255) > (original[index] & 255)
                    && (rising[index] & 255) < (peak[index] & 255),
                    "The selected surface should fade in: " + point);
        }
        int index = (Math.round(bottomRim.y) * W + Math.round(bottomRim.x)) * 4;
        assertEquals(original[index], peak[index], "The unselected bottom chip retains its colour");
        assertEquals(original[index + 1], peak[index + 1]);
        assertEquals(original[index + 2], peak[index + 2]);
        assertTrue((original[index + 1] & 255) > 50, "Sample must hit the bottom chip");
        int topIndex = (Math.round(top.y) * W + Math.round(top.x)) * 4;
        int middleIndex = (Math.round(middleRim.y) * W + Math.round(middleRim.x)) * 4;
        byte[] reduce = captureStackPreview(renderer, faces, x, y, diameter, thickness, 1, 1f, 200 * ms);
        assertArrayEquals(peak, reduce, "A new amount starts from the displayed selection");
        byte[] falling = captureStackPreview(renderer, faces, x, y, diameter, thickness, 1, 1f, 280 * ms);
        assertEquals(peak[topIndex], falling[topIndex], "A chip in both selections keeps its pulse");
        assertEquals(rising[middleIndex], falling[middleIndex], "The removed chip fades out");
        assertArrayEquals(falling,
                captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, 1f, 280 * ms),
                "Recalculating mid-fade preserves the current tint");
        assertArrayEquals(peak,
                captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, 1f, 440 * ms));
        assertArrayEquals(peak,
                captureStackPreview(renderer, faces, x, y, diameter, thickness, 0, 1f, 450 * ms),
                "Clearing hover starts a fade");
        assertArrayEquals(original,
                captureStackPreview(renderer, faces, x, y, diameter, thickness, 0, 1f, 610 * ms),
                "Clearing hover fades back to the original rack");
    }

    private static void verifyPreviewBrightnessFollowsHud(GdxPerspectiveTable renderer, Texture yellow) {
        float x = W * .5f, y = H * .5f, diameter = 85f, thickness = 12f;
        Texture[] faces = {yellow, yellow, yellow, yellow};
        captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, 0f, 1_000_000_000L);
        long time = 1_200_000_000L;
        var top = renderer.chipPointToScreen(x, y, 3 * thickness).cpy();
        var rim = renderer.chipPointToScreen(x, y - diameter / 2f, 2.5f * thickness).cpy();
        byte[] normalPeak = null;
        for (boolean danger : new boolean[]{false, true}) {
            float dimTime = danger ? 0f : (float) (1.5 * Math.PI / 5.2);
            float brightTime = (float) (.5 * Math.PI / (danger ? 6.4 : 5.2));
            float trough = CoronaPokerGdxTable.localHudTurnFramePulse(dimTime, danger);
            float peak = CoronaPokerGdxTable.localHudTurnFramePulse(brightTime, danger);
            assertEquals(0f, trough, .001f);
            assertEquals(1f, peak, .001f);
            byte[] dim = captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, trough, time);
            Color tint = CoronaPokerGdxTable.turnHudColor(danger);
            assertEquals(danger ? 0xd9343fff : 0xffad20ff, Color.rgba8888(tint));
            byte[] bright = captureStackPreview(renderer, faces, x, y, diameter, thickness, 2, peak, time, tint);
            for (var point : List.of(top, rim)) {
                int index = (Math.round(point.y) * W + Math.round(point.x)) * 4;
                assertTrue(pixelLuma(bright, index) > pixelLuma(dim, index) + 5f,
                        "Yellow chips brighten on the HUD peak, including in the timer warning");
                if (danger) {
                    assertTrue((bright[index] & 255) - (bright[index + 1] & 255)
                            > (normalPeak[index] & 255) - (normalPeak[index + 1] & 255),
                            "The warning tint must be redder on the face and rim");
                }
            }
            if (!danger) normalPeak = bright;
        }
    }

    private static float pixelLuma(byte[] frame, int index) {
        return .2126f * (frame[index] & 255) + .7152f * (frame[index + 1] & 255)
                + .0722f * (frame[index + 2] & 255);
    }

    private static byte[] captureStackPreview(GdxPerspectiveTable renderer, Texture[] faces,
            float x, float y, float diameter, float thickness, int previewCount, float pulse, long frameNanos) {
        return captureStackPreview(renderer, faces, x, y, diameter, thickness, previewCount, pulse,
                frameNanos, PREVIEW_GOLD);
    }

    private static byte[] captureStackPreview(GdxPerspectiveTable renderer, Texture[] faces,
            float x, float y, float diameter, float thickness, int previewCount, float pulse, long frameNanos,
            Color tint) {
        ScreenUtils.clear(Color.BLACK);
        renderer.beginChipFrame();
        renderer.beginStandingChipRack(frameNanos);
        renderer.addStandingChipPile(false, 0, 0, 0, 176, x, y, 3, diameter, thickness, 1f,
                null, previewCount);
        renderer.drawStandingChipRack(faces, 1f, tint, pulse);
        return ScreenUtils.getFrameBufferPixels(0, 0, W, H, false);
    }

    private static byte[] capture(GdxPerspectiveTable renderer, Texture[] faces, boolean pot,
            boolean front, boolean rack, boolean flight) {
        ScreenUtils.clear(Color.BLACK);
        renderer.beginChipFrame();
        if (rack) {
            renderer.beginStandingChipRack(0L);
            renderer.addStandingChipPile(pot, 0, 0, 0, 176, W * .5f, H * .5f, 12, D, THICKNESS, 1f, null, 0);
            renderer.drawStandingChipRack(faces, 1f, Color.GOLD, 0f);
        }
        if (flight) {
            // Over a diameter of horizontal clearance in both configurations.
            var pose = GdxChipContactsTest.flat(W * .5f, H * .5f + (front ? -1.05f : 1.05f) * D,
                    front ? D * 1.22f : 0f);
            renderer.beginChipRack();
            renderer.addFlyingTableChip(0, pose, D, THICKNESS);
            renderer.drawChipRack(faces, 1f, true, false);
        }
        return ScreenUtils.getFrameBufferPixels(0, 0, W, H, false);
    }

    private static byte[] flightGrid(GdxPerspectiveTable renderer, Texture[] faces, int groupSize) {
        ScreenUtils.clear(Color.BLACK);
        renderer.beginChipFrame();
        for (int i = 0; i < 63; i++) {
            if (i % groupSize == 0) renderer.beginChipRack();
            var point = renderer.boardAt((i % 9 + 1) * W / 10f, (i / 9 + 1) * H / 8f);
            var pose = GdxChipContactsTest.flat(point.x, point.y, 2f + i % 5);
            pose.pitch = .5f * (float) Math.sin(i);
            pose.roll = .45f * (float) Math.cos(i);
            renderer.addFlyingTableChip(0, pose, D * .5f, THICKNESS * .5f);
            if ((i + 1) % groupSize == 0) renderer.drawChipRack(faces, 1f, true, false);
        }
        byte[] image = ScreenUtils.getFrameBufferPixels(0, 0, W, H, false);
        int green = 0;
        for (int i = 0; i < image.length; i += 4) if (dominant(image, i, 1)) green++;
        assertTrue(green > 3000, "The grid must contain visible flying chips");
        return image;
    }

    private static boolean dominant(byte[] pixels, int i, int channel) {
        return (pixels[i + channel] & 255) > (pixels[i + 1 - channel] & 255) + 64;
    }

    private static Texture texture(Color color) {
        return texture(color, 8);
    }

    private static Texture texture(Color color, int width) {
        var pixmap = new Pixmap(width, 8, Pixmap.Format.RGBA8888);
        pixmap.setColor(color);
        pixmap.fill();
        try { return new Texture(pixmap); }
        finally { pixmap.dispose(); }
    }
}
