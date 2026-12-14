/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.tonikelope.coronapoker.core.CoronaPokerApplication;
import com.tonikelope.coronapoker.core.DatabaseService;
import com.tonikelope.coronapoker.core.PreferencesService;
import com.tonikelope.coronapoker.core.SecureRandomService;
import com.tonikelope.coronapoker.core.SqlIdentityTrustStore;
import com.tonikelope.coronapoker.core.UpdateService;
import com.tonikelope.coronapoker.core.UpdaterService;
import com.tonikelope.coronapoker.core.media.ModMediaCatalog;
import com.tonikelope.coronapoker.table.TableEventBridge;
import com.tonikelope.coronapoker.table.TableRenderer;
import com.tonikelope.coronapoker.table.TableSession;
import com.tonikelope.coronapoker.table.TableSnapshot;
import com.tonikelope.coronapoker.table.TableVisualEvent;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11C;

import static org.junit.jupiter.api.Assertions.*;

@Tag("certification")
class GdxTableOpeningRecoveryGpuTest {
    @Test
    void failureAndCancellationReleaseTheOpeningSceneBeforeAReplacement(@TempDir Path directory) {
        runSceneTest(directory, SceneTest::new);
    }

    static void runRetirementScenario(Path directory) {
        runSceneTest(directory, (shell, worker, failure) -> new RetirementTest(shell, failure));
    }

    private static void runSceneTest(Path directory, SceneFactory sceneFactory) {
        var prefs = new PreferencesService(directory.resolve("settings.properties"));
        var properties = prefs.properties();
        properties.setProperty(GdxSettingsContract.TABLE_VIEW_KEY, "3d");
        properties.setProperty("sonidos", "false");
        properties.setProperty("sonido_ascensor", "false");
        properties.setProperty("master_volume", "0");
        properties.setProperty("mostrar_videos_poker", "false");
        properties.setProperty("gdx_vsync", "false");
        properties.setProperty("gdx_fps_limit", "120");
        var database = new DatabaseService(directory.resolve("table.sqlite").toString());
        var config = new Lwjgl3ApplicationConfiguration();
        config.setInitialVisible(false);
        config.setWindowedMode(640, 400);
        config.setForegroundFPS(120);
        config.disableAudio(true);
        config.useVsync(false);
        var work = Executors.newSingleThreadExecutor(runnable -> {
            Thread worker = new Thread(runnable, "table-opening-regression-publisher");
            worker.setDaemon(true);
            return worker;
        });
        var failure = new AtomicReference<Throwable>();
        try (var application = new CoronaPokerApplication(List.of(prefs, new SecureRandomService(), database,
                new UpdateService("28.22", 1, () -> "28.22"),
                new UpdaterService(() -> directory.resolve("unused.jar"), command -> {})))) {
            application.start();
            application.menuReady();
            var settings = new GdxGamePresentationSettings(prefs, ModMediaCatalog.discover(directory));
            var shell = new GdxApplicationShell(new String[0], 120, application,
                    request -> CompletableFuture.failedFuture(new AssertionError("Unexpected lobby request")),
                    new GdxGameLogSink(directory.resolve("table.sqlite")), settings, new GdxGameText("en"),
                    language -> {}, new SqlIdentityTrustStore(database));
            new Lwjgl3Application(sceneFactory.create(shell, work, failure), config);
        } finally {
            work.shutdownNow();
        }
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private interface SceneFactory {
        ApplicationAdapter create(GdxApplicationShell shell, ExecutorService worker, AtomicReference<Throwable> failure);
    }

    private static final class RetirementTest extends ApplicationAdapter {
        private final GdxApplicationShell shell;
        private final AtomicReference<Throwable> failure;
        private Attempt attempt;
        private List<Integer> textures;
        private long deadline;
        private boolean retiredBeforeExit;

        private RetirementTest(GdxApplicationShell shell, AtomicReference<Throwable> failure) {
            this.shell = shell;
            this.failure = failure;
        }

        @Override public void create() {
            hidden();
            shell.create();
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        }

        @Override public void resize(int width, int height) {
            shell.resize(width, height);
        }

        @Override public void render() {
            try {
                assertTrue(System.nanoTime() < deadline, "Timed out before retiring the table");
                hidden();
                shell.render();
                if (field(shell, "startupIntro") != null) return;
                if (attempt == null) {
                    attempt = new Attempt();
                    return;
                }
                if (textures != null || !attempt.opening.isDone()) return;
                attempt.opening.join();
                Object table = field(shell, "table");
                assertNotNull(table);
                textures = fontTextures(table);
                attempt.session.close();
                Gdx.app.postRunnable(this::exitBeforeDeferredDisposal);
            } catch (Throwable problem) {
                failure.compareAndSet(null, problem);
                Gdx.app.exit();
            }
        }

        private void exitBeforeDeferredDisposal() {
            try {
                assertNull(field(shell, "pendingTableOpen"));
                assertNull(field(shell, "table"));
                assertNull(field(shell, "suspendedFinalTable"));
                assertSame(field(shell, "menu"), Gdx.input.getInputProcessor());
                assertEquals(1, attempt.closed.get());
                assertTrue(textures.stream().allMatch(GL11C::glIsTexture), "The deferred release already ran");
                retiredBeforeExit = true;
                System.out.printf("RETIRED_BEFORE_SHUTDOWN live_textures=%d%n", textures.size());
            } catch (Throwable problem) {
                failure.compareAndSet(null, problem);
            }
            Gdx.app.exit();
        }

        @Override public void dispose() {
            try {
                shell.dispose();
                if (!retiredBeforeExit) return;
                long liveTextures = textures.stream().filter(GL11C::glIsTexture).count();
                assertEquals(0, liveTextures, "Shutdown left textures from the retired table alive");
                System.out.printf("RETIRED_SHUTDOWN released=%d visible=0 focused=0 audio=false%n", textures.size());
            } catch (Throwable problem) {
                failure.compareAndSet(null, problem);
            } finally {
                if (attempt != null) attempt.session.close();
            }
        }
    }

    private static final class SceneTest extends ApplicationAdapter {
        private final GdxApplicationShell shell;
        private final ExecutorService worker;
        private final AtomicReference<Throwable> failure;
        private long deadline;
        private int scenario = -1;
        private int feltHandle;
        private Attempt attempt;
        private CompletableFuture<CompletionStage<Void>> publication;
        private CompletableFuture<Void> cancellation;
        private List<Integer> textures;
        private boolean interrupted;

        private SceneTest(GdxApplicationShell shell, ExecutorService worker, AtomicReference<Throwable> failure) {
            this.shell = shell;
            this.worker = worker;
            this.failure = failure;
        }

        @Override public void create() {
            hidden();
            shell.create();
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(65);
        }

        @Override public void resize(int width, int height) {
            shell.resize(width, height);
        }

        @Override public void render() {
            try {
                assertTrue(System.nanoTime() < deadline, "Timed out in opening scenario " + scenario);
                hidden();
                if (cancellation == null || cancellation.isDone()) shell.render();
                if (field(shell, "startupIntro") != null) return;
                if (attempt == null) {
                    attempt = new Attempt();
                    return;
                }
                if (scenario == -1) {
                    Object pending = field(shell, "pendingTableOpen");
                    if (!interrupted && pending != null) {
                        assertNull(field(pending, "table"), "Log setup and construction shared a frame");
                        attempt.session.close();
                        interrupted = true;
                    } else if (interrupted && attempt.opening.isDone() && pending == null) {
                        assertTrue(attempt.opening.isCompletedExceptionally());
                        assertEquals(0, attempt.started.get());
                        assertNull(field(shell, "table"));
                        interrupted = false;
                        attempt = null;
                        scenario = 0;
                    }
                } else if (scenario < 3) {
                    interruptOpening();
                } else if (scenario == 3 && attempt.opening.isDone()) {
                    attempt.opening.join();
                    assertEquals(1, attempt.started.get());
                    assertEquals(List.of(1L, 2L), attempt.sequences);
                    Object scene = field(shell, "table");
                    assertNotNull(scene);
                    textures = fontTextures(scene);
                    attempt.session.close();
                    scenario++;
                } else if (scenario == 4 && textures.stream().noneMatch(GL11C::glIsTexture)) {
                    verifyReplacementClose();
                    attempt = new Attempt();
                    scenario++;
                } else if (scenario == 5 && field(shell, "table") != null) {
                    assertFalse(attempt.rendererOpening.isDone(), "Shutdown must happen before the opening signal");
                    textures = fontTextures(field(shell, "table"));
                    scenario++;
                    Gdx.app.exit();
                }
            } catch (Throwable problem) {
                failure.compareAndSet(null, problem);
                Gdx.app.exit();
            }
        }

        private void interruptOpening() throws Exception {
            Object pending = field(shell, "pendingTableOpen");
            if (!interrupted) {
                if (pending != null && publication == null) {
                    var events = attempt.events;
                    publication = CompletableFuture.supplyAsync(() -> events.publishAuthoritative(
                            GdxTableOpeningRecoveryGpuTest::readyEvent), worker);
                    return;
                }
                if (publication == null || !publication.isDone()) return;
                Object scene;
                if (scenario == 2) {
                    scene = field(shell, "table");
                } else {
                    if (pending == null || !(Boolean) field(pending, "creationComplete")) return;
                    scene = field(pending, "table");
                }
                if (scene == null) return;
                assertFalse(publication.join().toCompletableFuture().isDone(), "Publication was not queued yet");
                assertFalse(attempt.rendererOpening.isDone(), "The renderer already opened");
                var felt = (GdxPreparedFelt) field(field(shell, "menu"), "feltTexture");
                assertSame(felt, field(scene, "feltTexture"), "Reuploaded the lobby felt");
                feltHandle = felt.texture.getTextureObjectHandle();
                textures = fontTextures(scene);
                interrupted = true;
                if (scenario == 0) {
                    accessible(pending, "handoffStep").setInt(pending, Integer.MAX_VALUE);
                } else {
                    var observed = new CompletableFuture<Void>();
                    cancellation = CompletableFuture.runAsync(attempt.session::close, worker).thenCompose(ignored -> {
                        Gdx.app.postRunnable(() -> observed.complete(null));
                        return observed;
                    });
                }
                return;
            }
            if (!attempt.opening.isDone() || (cancellation != null && !cancellation.isDone())) return;
            assertTrue(attempt.opening.isCompletedExceptionally());
            if (scenario == 0) {
                var failure = assertThrows(CompletionException.class, attempt.opening::join);
                assertEquals("Unknown GDX table handoff step", failure.getCause().getMessage());
            }
            assertTrue(publication.join().toCompletableFuture().isCompletedExceptionally());
            assertTrue(attempt.sequences.isEmpty());
            assertEquals(0, attempt.started.get());
            assertEquals(1, attempt.closed.get());
            assertNull(pending, "Abandoned opening still owns the pending scene");
            assertNull(field(shell, "table"), "Abandoned opening still owns the active scene");
            assertTrue(attempt.rendererOpening.isCompletedExceptionally(), "Native opening barrier is unresolved");
            assertSame(field(shell, "menu"), Gdx.input.getInputProcessor());
            if (scenario == 2 && textures.stream().anyMatch(GL11C::glIsTexture)) return;
            assertTrue(GL11C.glIsTexture(feltHandle), "Cancelling a table freed the frontend felt");
            for (int handle : textures) assertFalse(GL11C.glIsTexture(handle), "Opening texture was not released");
            System.out.printf("OPENING_RECOVERY scenario=%d released=%d queued_failed=true%n", scenario, textures.size());
            scenario++;
            attempt = null;
            publication = null;
            cancellation = null;
            interrupted = false;
            if (scenario == 3) {
                attempt = new Attempt();
                attempt.events.publishAuthoritative(GdxTableOpeningRecoveryGpuTest::readyEvent);
                attempt.events.publishAuthoritative(GdxTableOpeningRecoveryGpuTest::readyEvent);
            }
        }

        private void verifyReplacementClose() throws ReflectiveOperationException {
            assertNull(field(shell, "pendingTableOpen"));
            assertNull(field(shell, "table"));
            assertSame(field(shell, "menu"), Gdx.input.getInputProcessor());
            assertEquals(1, attempt.closed.get());
            hidden();
            System.out.println("REPLACEMENT scenes_closed=true ordered_events=2 visible=0 focused=0 audio=false");
        }

        @Override public void dispose() {
            if (scenario != 6) {
                if (attempt != null) attempt.session.close();
                shell.dispose();
                return;
            }
            try {
                shell.dispose();
                assertFalse(GL11C.glIsTexture(feltHandle), "Shutdown leaked the shared felt");
                assertTrue(attempt.rendererOpening.isCancelled());
                assertTrue(attempt.opening.isCompletedExceptionally());
                assertEquals(0, attempt.started.get());
                assertEquals(1, attempt.closed.get());
                for (int handle : textures) assertFalse(GL11C.glIsTexture(handle), "Shutdown texture was not released");
                System.out.printf("OPENING_SHUTDOWN released=%d opening_cancelled=true%n", textures.size());
            } catch (Throwable problem) {
                failure.compareAndSet(null, problem);
            } finally {
                attempt.session.close();
            }
        }
    }

    private static List<Integer> fontTextures(Object scene) throws ReflectiveOperationException {
        var handles = new ArrayList<Integer>();
        for (String name : List.of("dialogAmountFont", "settingsTitleFont", "settingsHeadingFont",
                "settingsActionFont", "settingsBodyFont", "settingsSmallFont", "settingsNumericFont",
                "settingsTinyFont")) {
            for (var region : ((BitmapFont) field(scene, name)).getRegions()) {
                int handle = region.getTexture().getTextureObjectHandle();
                assertTrue(GL11C.glIsTexture(handle), "Expected a live texture for " + name);
                handles.add(handle);
            }
        }
        return handles;
    }

    private static final class Attempt {
        private final TableEventBridge events = new TableEventBridge();
        private final AtomicInteger started = new AtomicInteger();
        private final AtomicInteger closed = new AtomicInteger();
        private final List<Long> sequences = new ArrayList<>();
        private final TableSession session = new TableSession(snapshot(), command -> {}, events,
                () -> {
                    started.incrementAndGet();
                    return CompletableFuture.completedFuture(null);
                }, closed::incrementAndGet);
        private final CompletableFuture<Void> opening;
        private CompletableFuture<Void> rendererOpening;

        private Attempt() {
            var renderer = new GdxTableRenderer(session.commands());
            opening = session.attach(new TableRenderer() {
                @Override public CompletionStage<Void> open(TableSnapshot initialState) {
                    rendererOpening = renderer.open(initialState).toCompletableFuture();
                    return rendererOpening;
                }

                @Override public CompletionStage<Void> render(TableVisualEvent event) {
                    sequences.add(event.sequence());
                    return renderer.render(event);
                }

                @Override public void close() {
                    renderer.close();
                }
            }).toCompletableFuture();
        }
    }

    private static TableSnapshot snapshot() {
        var local = new TableSnapshot.PlayerSnapshot("local", 100, 0, 0, true,
                false, false, false, 0, 0, 0, 0, false, false, TableSnapshot.Position.DEALER,
                TableSnapshot.Decision.NONE, TableSnapshot.ActionKind.NONE, "", "", List.of(), 100, 0, false);
        return new TableSnapshot(1, "local", TableSnapshot.Street.PREFLOP,
                0, "", false, List.of(local), List.of());
    }

    private static TableVisualEvent readyEvent(long sequence) {
        return new TableVisualEvent.PreparationStatus(sequence, TableVisualEvent.PreparationStatus.Phase.READY);
    }

    private static void hidden() {
        long window = ((Lwjgl3Graphics) Gdx.graphics).getWindow().getWindowHandle();
        assertEquals(GLFW.GLFW_FALSE, GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_VISIBLE));
        assertEquals(GLFW.GLFW_FALSE, GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED));
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        return accessible(owner, name).get(owner);
    }

    private static Field accessible(Object owner, String name) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
