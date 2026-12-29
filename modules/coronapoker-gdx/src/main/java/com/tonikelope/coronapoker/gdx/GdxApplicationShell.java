package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.tonikelope.coronapoker.core.CoronaPokerApplication;
import com.tonikelope.coronapoker.core.DatabaseService;
import com.tonikelope.coronapoker.core.NewGameSessionGateway;
import com.tonikelope.coronapoker.core.PreferencesService;
import com.tonikelope.coronapoker.core.RecoverableGameRepository;
import com.tonikelope.coronapoker.core.SecureRandomService;
import com.tonikelope.coronapoker.core.StatsRepository;
import com.tonikelope.coronapoker.core.UpdateService;
import com.tonikelope.coronapoker.core.UpdaterService;
import com.tonikelope.coronapoker.core.LobbySession;
import com.tonikelope.coronapoker.core.LobbySnapshot;
import com.tonikelope.coronapoker.core.IdentityTrustStore;
import com.tonikelope.coronapoker.core.game.GameDialogSink;
import com.tonikelope.coronapoker.table.TableCommandSink;
import com.tonikelope.coronapoker.table.TableSession;
import com.tonikelope.coronapoker.table.TableSnapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.text.MessageFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;

/** Single-window host for every native GDX screen and overlay. */
final class GdxApplicationShell extends ApplicationAdapter {

    private static final Logger LOGGER = Logger.getLogger(
            GdxApplicationShell.class.getName());

    private static final float FRAME_RATE_WINDOW_SETTLE_SECONDS = 0.25f;
    private static final float FRAME_RATE_HAND_REFRESH_SECONDS = 10f;
    private static final AtomicReference<GdxApplicationShell> ACTIVE =
            new AtomicReference<>();

    private final String[] applicationArgs;
    private final int refreshRate;
    private final CoronaPokerApplication application;
    private final NewGameSessionGateway sessionGateway;
    private final GdxGameLogSink gameLog;
    private final GdxGamePresentationSettings presentationSettings;
    private final GdxGameText gameText;
    private final Consumer<String> languageChanged;
    private final IdentityTrustStore identityTrust;
    private String updateReadyFile = System.getenv("CORONAPOKER_UPDATE_READY_FILE_V1");
    private final ArrayDeque<IdentityTrustStore.IdentityChange>
            pendingIdentityPopups = new ArrayDeque<>();
    private final ArrayList<String> pendingIdentityGameLogNotices =
            new ArrayList<>();
    private GdxScreenWakeLock screenWakeLock;
    private final GdxAudioDevices.OutputHotplugMonitor outputHotplugMonitor =
            new GdxAudioDevices.OutputHotplugMonitor();
    private Boolean independentWakeLockRequired;
    private PreferencesService preferences;
    private GdxFrontendScreen menu;
    private ExitRequest exitRequest;
    private volatile LobbySession lobby;
    private CoronaPokerGdxTable startupIntro;
    private ShaderProgram allInFireShader;
    private GdxRackBatch rackBatch;
    private volatile CoronaPokerGdxTable table;
    private TableOpen pendingTableOpen;
    private TableOpen activeTableOpen;
    private CoronaPokerGdxTable suspendedFinalTable;
    private final LinkedHashSet<CoronaPokerGdxTable> retiredTables = new LinkedHashSet<>();
    private boolean splashCloseScheduled;
    private GdxDisplayChangeEvents displayChangeEvents;
    private float frameRateMonitorAge;
    private float frameRateWindowSettle;
    private int frameRateHand;
    private boolean frameRateMonitorPending = true;
    private boolean displayWindowDragging;
    private int frameRateMonitorRefresh;
    private int appliedForegroundFps = -1;
    private GdxWindowsFramePacer framePacer;
    private Boolean appliedVsync;
    private JvmDeadlockWatchdog deadlockWatchdog;
    private volatile boolean fatalDeadlockExitRequested;

    GdxApplicationShell(String[] applicationArgs, int refreshRate,
            CoronaPokerApplication application,
            NewGameSessionGateway sessionGateway, GdxGameLogSink gameLog,
            GdxGamePresentationSettings presentationSettings,
            GdxGameText gameText, Consumer<String> languageChanged,
            IdentityTrustStore identityTrust) {
        this.applicationArgs = applicationArgs.clone();
        this.refreshRate = refreshRate;
        this.frameRateMonitorRefresh = refreshRate > 0 ? refreshRate : 60;
        this.application = Objects.requireNonNull(application, "application");
        this.sessionGateway = Objects.requireNonNull(sessionGateway, "sessionGateway");
        this.gameLog = Objects.requireNonNull(gameLog, "gameLog");
        this.presentationSettings = Objects.requireNonNull(
                presentationSettings, "presentationSettings");
        this.gameText = Objects.requireNonNull(gameText, "gameText");
        this.languageChanged = Objects.requireNonNull(languageChanged,
                "languageChanged");
        this.identityTrust = Objects.requireNonNull(identityTrust,
                "identityTrust");
    }

    static GdxApplicationShell active() {
        return ACTIVE.get();
    }

    private boolean canExitFromMenu() {
        return table == null && pendingTableOpen == null && lobby == null
                && exitRequest == null;
    }

    void exitForProfileBackup(GdxProfileBackupTransfer.Request request) {
        if (!canExitFromMenu()) return;
        exitRequest = new ExitRequest(Objects.requireNonNull(request), null);
        Gdx.app.exit();
    }

    boolean exitForSettingsRestart() throws IOException {
        if (!canExitFromMenu()) return false;
        ProcessBuilder restart = GdxMacFirstThread.applicationProcess(applicationArgs);
        preferences.save();
        exitRequest = new ExitRequest(null, restart);
        Gdx.app.exit();
        return true;
    }

    ExitRequest exitRequest() {
        return exitRequest;
    }

    record ExitRequest(GdxProfileBackupTransfer.Request backup, ProcessBuilder restart) {
    }

    static GdxApplicationShell requireActive() {
        GdxApplicationShell shell = active();
        if (shell == null) {
            throw new IllegalStateException("The native GDX application shell is not active");
        }
        return shell;
    }

    /**
     * Native window-close requests must respect the same confirmation contract
     * as the active scene's exit action. Returning {@code false} keeps GLFW
     * alive while the frontend or table displays its confirmation dialog.
     */
    boolean requestWindowClose() {
        if (menu == null || startupIntro != null) return true;
        Gdx.app.postRunnable(() -> {
            CoronaPokerGdxTable current = table;
            if (current != null) {
                current.requestWindowClose();
            } else if (menu != null) {
                menu.requestApplicationExit();
            }
        });
        return false;
    }

    @Override
    public void create() {
        if (!ACTIVE.compareAndSet(null, this)) {
            throw new IllegalStateException("Only one GDX application shell may be active");
        }
        GdxSystemDiagnostics.record();
        verifyGrantedBackBufferQuality();
        preferences = application.service(PreferencesService.class);
        GdxVisualEffects.synchronize(preferences.properties());
        deadlockWatchdog = new JvmDeadlockWatchdog(5_000L,
                JvmDeadlockWatchdog::detectJvmDeadlock,
                this::handleFatalDeadlock);
        deadlockWatchdog.start();
        DatabaseService database = application.service(DatabaseService.class);
        menu = new GdxFrontendScreen(
                preferences, sessionGateway, new RecoverableGameRepository(
                        database),
                identityTrust, application.service(SecureRandomService.class).generator(),
                opened -> {
                    application.sessionOpened();
                    lobby = opened.lobby();
                    menu.openLobby(lobby);
                    awaitTable(lobby);
                }, () -> {
                    lobby = null;
                    pendingIdentityPopups.clear();
                    pendingIdentityGameLogNotices.clear();
                    application.returnedToMenu();
        }, presentationSettings, gameText, languageChanged,
                application.service(UpdateService.class),
                application.service(UpdaterService.class),
                new StatsRepository(database));
        menu.holdStartupAudio();
        menu.create();
        // Creating a shared GLFW context is synchronous even when the draw
        // runs on a worker. Start the selected pipelines before the intro
        // clock. Table creation rechecks the context and settings on demand.
        if (presentationSettings.actualMsaaSamples() >= 2 && GdxSharedGlPipelinePreparation.supported()) {
            if (presentationSettings.shuffleAnimation()) {
                GdxRiffleShuffle.prepareTablePipeline(presentationSettings.requestedCardRenderingMode());
            }
            if (GdxAppearanceOptions.perspectiveTable(preferences.properties())) {
                GdxPerspectiveTable.prepareStandingChipPipeline(presentationSettings.actualMsaaSamples());
            }
        }
        rackBatch = GdxRackBatch.create();
        allInFireShader = CoronaPokerGdxTable.createAllInFireShader();
        long fireWarmup = beginAllInFireWarmup();
        try {
            startupIntro = new CoronaPokerGdxTable(refreshRate,
                    () -> Gdx.app.postRunnable(this::finishStartupIntro),
                    menu::releaseStartupAudio, preferences, presentationSettings);
            startupIntro.shareRackBatch(rackBatch);
            startupIntro.create();
            startupIntro.resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
            if (fireWarmup != 0L) {
                // Finish the draw before the intro clock starts or its first frame can swap.
                int status = GL32C.glClientWaitSync(fireWarmup, GL32C.GL_SYNC_FLUSH_COMMANDS_BIT, 1_000_000_000L);
                if (status != GL32C.GL_ALREADY_SIGNALED && status != GL32C.GL_CONDITION_SATISFIED) {
                    GL11C.glFinish();
                }
            }
        } finally {
            if (fireWarmup != 0L) GL32C.glDeleteSync(fireWarmup);
        }
        Gdx.input.setInputProcessor(null);
        // Re-apply the swap interval after the native window and its target
        // monitor exist. On mixed-refresh Windows desktops the configuration
        // flag alone can otherwise remain tied to the primary display.
        displayChangeEvents = GdxDisplayChangeEvents.attach(Gdx.graphics,
                this::requestMonitorRefresh, this::windowPositionChanged, this::windowDragging);
        applySelectedVsync(true);
        framePacer = GdxWindowsFramePacer.tryCreate(fps -> {
            framePacer = null;
            Gdx.graphics.setForegroundFPS(fps);
        });
        if (framePacer != null) Gdx.graphics.setForegroundFPS(0);
        updateForegroundFrameRate(0f);
        synchronizeScreenWakeLock();
    }

    private long beginAllInFireWarmup() {
        if (allInFireShader == null || !presentationSettings.allInFireAnimation()
                || !hasAmdDriverOnWindows()) return 0L;
        try {
            CoronaPokerGdxTable.prepareAllInFirePipeline(allInFireShader);
            if (GL.getCapabilities().OpenGL32) {
                long fence = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
                if (fence != 0L) {
                    // Give the driver a head start while the intro assets load.
                    GL11C.glFlush();
                    return fence;
                }
            }
            GL11C.glFinish();
        } catch (RuntimeException error) {
            LOGGER.log(Level.WARNING, "Could not prepare the ALL-IN fire pipeline", error);
        }
        return 0L;
    }

    private static boolean hasAmdDriverOnWindows() {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return false;
        String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
        if (vendor == null) return false;
        vendor = vendor.toLowerCase(Locale.ROOT);
        return vendor.startsWith("ati technologies") || vendor.startsWith("advanced micro devices")
                || vendor.startsWith("amd");
    }

    private void verifyGrantedBackBufferQuality() {
        int grantedSamples = defaultFramebufferSamples();
        presentationSettings.setActualMsaaSamples(grantedSamples);
        System.out.println("GDX back buffer: requested MSAA "
                + presentationSettings.windowMsaaRequest()
                + "x, driver granted " + grantedSamples + " sample(s)");
    }

    static int defaultFramebufferSamples() {
        if (!GL.getCapabilities().OpenGL30) {
            return Math.max(0, GL11C.glGetInteger(GL13C.GL_SAMPLES));
        }
        int previous = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        if (previous != 0) GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, 0);
        try {
            return Math.max(0, GL11C.glGetInteger(GL13C.GL_SAMPLES));
        } finally {
            if (previous != 0) GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, previous);
        }
    }

    private void awaitTable(LobbySession lobby) {
        lobby.tableSession().whenComplete((session, failure) ->
                Gdx.app.postRunnable(() -> {
                    // A Leave/failed connection may retire this lobby while
                    // its table future is completing on a network thread.  A
                    // stale completion must never open a table over the menu
                    // (or over a newer lobby).  Close the orphaned table
                    // session so its controller/network workers are released.
                    if (this.lobby != lobby) {
                        if (session != null) session.close();
                        return;
                    }
                    if (failure != null) {
                        if (menu != null && lobby.snapshot().startingOrStarted()) {
                            menu.showSessionError(rootMessage(failure));
                        }
                        return;
                    }
                    attachTable(lobby, session);
                }));
    }

    private void attachTable(LobbySession owner, TableSession session) {
        if (lobby != owner) {
            session.close();
            return;
        }
        if (table != null) {
            session.close();
            menu.showSessionError(gameText.translate(
                    "gdx.table.already_open"));
            return;
        }
        GdxTableRenderer renderer = new GdxTableRenderer(session.commands());
        session.attach(renderer).whenComplete((ignored, failure) ->
                Gdx.app.postRunnable(() -> {
                    if (lobby != owner) {
                        renderer.close();
                        return;
                    }
                    if (failure == null) {
                        if (renderer.isRendering(table)) application.tableEntered();
                    } else {
                        renderer.close();
                        if (!renderer.openingWasCancelled()) menu.showSessionError(rootMessage(failure));
                    }
                }));
    }

    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null) root = root.getCause();
        return root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
    }

    private void handleFatalDeadlock(String report) {
        System.err.println("FATAL JVM DEADLOCK DETECTED");
        System.err.println(report);
        try {
            Gdx.app.postRunnable(() -> {
                if (fatalDeadlockExitRequested) return;
                fatalDeadlockExitRequested = true;
                String message = gameText.translate("error.fatal_deadlock");
                CoronaPokerGdxTable current = table;
                if (current != null) {
                    GdxTableDialog dialog = new GdxTableDialog(
                            GdxTableDialog.Kind.ERROR, message,
                            GameDialogSink.Icon.STOP, 960, 0);
                    current.showDialog(dialog);
                    dialog.result().whenComplete((ignored, failure) ->
                            Gdx.app.postRunnable(Gdx.app::exit));
                } else if (menu != null) {
                    menu.showSessionError(message);
                }
            });
        } catch (Throwable ignored) {
            // The render thread itself may be one side of the deadlock.
        }
        Thread fallback = new Thread(() -> {
            try {
                Thread.sleep(15_000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            System.exit(1);
        }, "coronapoker-deadlock-exit");
        fallback.setDaemon(true);
        fallback.start();
    }

    @Override
    public void render() {
        synchronizeScreenWakeLock();
        // LWJGL swaps the window before draining application runnables. Put
        // one preparation step ahead of the frame limiter so it uses the time
        // left after presenting the lobby instead of delaying its progress bar.
        TableOpen opening = pendingTableOpen;
        TableOpen tracked = opening != null ? opening : activeTableOpen;
        if (tracked != null && tracked.timing != null) {
            var timing = tracked.timing;
            if (timing.sample(System.nanoTime(), opening != null,
                    opening != null && opening.creationComplete,
                    table != null && table.initialStackFilling())) {
                tracked.timing = null;
                CompletableFuture.runAsync(() -> LOGGER.info(timing.summary()));
            }
        }
        if (opening != null && !opening.creationComplete) {
            Gdx.app.postRunnable(() -> {
                if (pendingTableOpen == opening) advancePendingTableOpen();
            });
        }
        updateForegroundFrameRate(Math.min(Gdx.graphics.getDeltaTime(), 0.1f));
        if (preferences != null) {
            boolean topologyChanged = outputHotplugMonitor.update(
                    preferences.properties(),
                    Math.min(Gdx.graphics.getDeltaTime(), 0.1f));
            if (topologyChanged) {
                boolean available = outputHotplugMonitor.outputAvailable();
                if (!available) GdxVoicePlayback.stop();
                if (menu != null) {
                    menu.audioOutputAvailabilityChanged(available);
                }
                CoronaPokerGdxTable current = table;
                if (current != null) {
                    current.audioOutputAvailabilityChanged(available);
                }
            }
        }
        CoronaPokerGdxTable intro = startupIntro;
        if (intro != null) {
            intro.render();
            scheduleJvmSplashClose();
            return;
        }
        processIdentityChanges();
        CoronaPokerGdxTable current = table;
        if (current == null) {
            frameRateHand = 0;
            menu.render();
            if (updateReadyFile != null) {
                String readyFile = updateReadyFile;
                updateReadyFile = null;
                Gdx.app.postRunnable(() -> reportUpdateReady(readyFile));
            }
            // Keep the input and music handoff on the final lobby draw.
            if (opening != null && opening.creationComplete) advancePendingTableOpen();
        } else {
            current.render();
            updateFrameRateHand(current.frameRateHandNumber());
        }
        if (framePacer != null && current == null && table != null) {
            framePacer.deferWaitUntilDrawn(appliedVsync, frameRateMonitorRefresh);
        } else if (framePacer != null) {
            framePacer.finishEarlyFrame();
        }
        scheduleJvmSplashClose();
    }

    private static void reportUpdateReady(String readyFile) {
        try {
            Path marker = Path.of(readyFile);
            // The updater owns the temporary directory and removes it when done.
            if (marker.isAbsolute() && marker.endsWith("ready")
                    && marker.getParent().getFileName() != null
                    && marker.getParent().getFileName().toString().startsWith("coronapoker-startup-")) {
                Files.createFile(marker);
            }
        } catch (IOException | InvalidPathException failure) {
            LOGGER.log(Level.WARNING, "Could not confirm startup to the updater", failure);
        }
    }

    /** Applies the selected cap live and follows the window between monitors. */
    private void updateForegroundFrameRate(float delta) {
        Boolean previousVsync = appliedVsync;
        applySelectedVsync(false);
        if (!Objects.equals(previousVsync, appliedVsync)) requestMonitorRefresh();
        int target = presentationSettings.requestedFrameRateLimit();
        if (appliedVsync || target == 0) {
            frameRateMonitorAge = Math.min(FRAME_RATE_HAND_REFRESH_SECONDS, frameRateMonitorAge + delta);
            frameRateWindowSettle = Math.max(0f, frameRateWindowSettle - delta);
            if (frameRateMonitorPending && !displayWindowDragging && frameRateWindowSettle == 0f) {
                frameRateMonitorPending = false;
                frameRateMonitorAge = 0f;
                int refreshRate = GdxDisplayModeController.monitorRefreshRate(Gdx.graphics);
                if (refreshRate > 0) {
                    frameRateMonitorRefresh = refreshRate;
                }
            }
            target = presentationSettings.effectiveFrameRateLimit(frameRateMonitorRefresh);
        } else {
            // A fixed cap without VSync needs no native monitor query.
            // Refresh immediately if the player switches to a display-dependent cap.
            requestMonitorRefresh();
        }
        if (framePacer != null) {
            framePacer.schedule(target);
        } else if (target != appliedForegroundFps) {
            Gdx.graphics.setForegroundFPS(target);
        }
        appliedForegroundFps = target;
    }

    void requestMonitorRefresh() {
        frameRateMonitorPending = true;
    }

    void windowPositionChanged() {
        frameRateWindowSettle = FRAME_RATE_WINDOW_SETTLE_SECONDS;
        requestMonitorRefresh();
    }

    void windowDragging(boolean dragging) {
        displayWindowDragging = dragging;
    }

    void updateFrameRateHand(int handNumber) {
        if (handNumber == frameRateHand) return;
        frameRateHand = handNumber;
        if (handNumber > 0 && frameRateMonitorAge >= FRAME_RATE_HAND_REFRESH_SECONDS) {
            requestMonitorRefresh();
        }
    }

    /** Keeps the native swap interval synchronized with the live preference. */
    private void applySelectedVsync(boolean force) {
        boolean selected = presentationSettings.vsyncEnabled();
        if (force || appliedVsync == null || appliedVsync != selected) {
            Gdx.graphics.setVSync(selected);
            appliedVsync = selected;
        }
    }

    boolean audioOutputAvailable() {
        return outputHotplugMonitor.outputAvailable();
    }

    /**
     * GLFW owns display-sleep inhibition while its window is attached to a
     * monitor in native fullscreen. CoronaPoker supplies the native inhibitor
     * for windowed surfaces, including borderless fullscreen on X11 and Windows.
     */
    private void synchronizeScreenWakeLock() {
        boolean required = GdxDisplayModeController
                .requiresIndependentWakeLock(Gdx.graphics.isFullscreen());
        if (Boolean.valueOf(required).equals(independentWakeLockRequired)) {
            return;
        }
        independentWakeLockRequired = required;
        if (!required) {
            if (screenWakeLock != null) screenWakeLock.close();
            screenWakeLock = null;
            return;
        }
        screenWakeLock = GdxScreenWakeLock.forCurrentPlatform();
        screenWakeLock.acquire();
    }

    private void scheduleJvmSplashClose() {
        if (splashCloseScheduled) return;
        splashCloseScheduled = true;
        // Close on the next render-loop turn so the first GDX frame has already
        // reached the swap chain. This is the same official GIF declared by Swing.
        Gdx.app.postRunnable(() -> {
            try {
                java.awt.SplashScreen splash = java.awt.SplashScreen.getSplashScreen();
                if (splash != null) splash.close();
            } catch (RuntimeException ignored) {
                // Launchers without JVM splash support simply have nothing to close.
            }
        });
    }

    @Override
    public void resize(int width, int height) {
        // A window can cross to another refresh-rate monitor. Rebinding VSync
        // here keeps GLFW's swap interval attached to the active context.
        requestMonitorRefresh();
        applySelectedVsync(true);
        CoronaPokerGdxTable intro = startupIntro;
        if (intro != null) {
            intro.resize(width, height);
            return;
        }
        CoronaPokerGdxTable current = table;
        if (current != null) {
            current.resize(width, height);
        }
        if (menu != null) {
            menu.resize(width, height);
        }
    }

    void openTable(TableSnapshot initialState, TableCommandSink commands,
            Consumer<CoronaPokerGdxTable> opened,
            CompletableFuture<Void> openingBarrier, BooleanSupplier cancelled) {
        Objects.requireNonNull(initialState, "initialState");
        Objects.requireNonNull(commands, "commands");
        Objects.requireNonNull(opened, "opened");
        Objects.requireNonNull(openingBarrier, "openingBarrier");
        Objects.requireNonNull(cancelled, "cancelled");
        LobbySession owner = lobby;
        Gdx.app.postRunnable(() -> {
            if (openingBarrier.isDone()) return;
            if (cancelled.getAsBoolean() || lobby != owner) {
                openingBarrier.cancel(false);
                return;
            }
            if (table != null || pendingTableOpen != null) {
                openingBarrier.completeExceptionally(
                        new IllegalStateException("A GDX table scene is already open"));
                return;
            }
            pendingTableOpen = new TableOpen(() -> new CoronaPokerGdxTable(
                    refreshRate, new GdxTableViewState(initialState), commands,
                    () -> {
                        TableOpen active = activeTableOpen;
                        if (active == null || active.openingBarrier != openingBarrier
                                || table != active.table || openingBarrier.isDone()) return;
                        if (active.owner != lobby || cancelled.getAsBoolean()) {
                            closeTable(openingBarrier);
                        } else {
                            opened.accept(active.table);
                        }
                    }, gameLog, preferences, owner,
                    presentationSettings, identityTrust), owner, openingBarrier, cancelled);
        });
    }

    private void beginTableLog(LobbySession owner) {
        gameLog.reset();
        LobbySnapshot lobbyState = owner == null ? null : owner.snapshot();
        for (String endpointLine : tableConnectionEndpointLines(
                lobbyState != null && lobbyState.host(),
                lobbyState == null ? "unknown" : menu.displayedLobbyEndpoint(lobbyState),
                menu.tablePublicAddress(), gameText)) {
            gameLog.print(endpointLine);
            LOGGER.log(Level.INFO, endpointLine);
        }
        flushPendingIdentityGameLogNotices();
    }

    private void advancePendingTableOpen() {
        TableOpen pending = pendingTableOpen;
        if (pending == null) return;
        if (pending.owner != lobby || pending.cancelled.getAsBoolean() || pending.openingBarrier.isDone()) {
            cancelPendingTableOpen(pending);
            return;
        }
        try {
            // File creation, scene construction and starting the shared GL
            // context can each take a whole frame on a cold launch. Keep the
            // lobby drawing and recheck cancellation between those steps.
            if (!pending.logReady) {
                beginTableLog(pending.owner);
                pending.logReady = true;
                return;
            }
            if (pending.factory != null) {
                pending.table = pending.factory.get();
                pending.factory = null;
                pending.table.shareBackgroundMusic(menu.tableBackgroundMusic());
                pending.table.shareMediaFrontend(menu);
                pending.table.shareAllInFireShader(allInFireShader);
                pending.table.shareRackBatch(rackBatch);
                return;
            }
            if (!pending.creationComplete) {
                if (!pending.table.createNextPhase()) return;
                pending.creationComplete = true;
                return;
            }
            switch (pending.handoffStep++) {
                case 0 -> menu.suspendForTable(true);
                case 1 -> pending.table.resize(Gdx.graphics.getWidth(),
                        Gdx.graphics.getHeight());
                case 2 -> flushPendingIdentityGameLogNotices();
                case 3 -> {
                    table = pending.table;
                    activeTableOpen = pending;
                    menu.transferLobbyNoticeTo(table);
                    table.continuePreparationAnimation(
                            menu.preparationAnimationTime(), appliedForegroundFps);
                    menu.pokerVideoOverlay().minimizeForTable();
                    // The lobby keeps its last hit map while the table is
                    // visible. Leaving it installed would make one table click
                    // reach the raw table input on press and a hidden lobby
                    // control on release.
                    Gdx.input.setInputProcessor(pending.table.inputProcessor());
                    pendingTableOpen = null;
                    // The persistent frontend still renders on every earlier
                    // handoff step and therefore owns the shared decoder until
                    // this exact scene boundary. Starting it any sooner lets
                    // the next frontend frame pause it again, which left a
                    // hot-joining client silent until the user toggled music.
                    table.activateBackgroundMusic();
                }
                default -> throw new IllegalStateException(
                        "Unknown GDX table handoff step");
            }
        } catch (Throwable error) {
            pendingTableOpen = null;
            boolean handedOff = activeTableOpen == pending;
            activeTableOpen = null;
            table = null;
            failTableOpening(pending.table, pending.openingBarrier, handedOff, error);
        }
    }

    private void failTableOpening(CoronaPokerGdxTable scene, CompletableFuture<Void> openingBarrier,
            boolean handedOff, Throwable failure) {
        try {
            if (scene != null) scene.disposeFailedCreation();
        } catch (Throwable cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
        try {
            restoreFrontendInput();
            if (handedOff) menu.pokerVideoOverlay().restoreAfterTable();
            menu.resumeMusic();
            if (!openingBarrier.isCancelled()) {
                menu.showSessionError(gameText.translate("gdx.table.open_failed_detail", rootMessage(failure)));
            }
        } catch (Throwable restoreFailure) {
            failure.addSuppressed(restoreFailure);
        } finally {
            openingBarrier.completeExceptionally(failure);
            LOGGER.log(Level.WARNING, "Could not open the GDX table scene", failure);
        }
    }

    static List<String> tableConnectionEndpointLines(boolean host,
            String endpoint, String publicAddress, GdxGameText text) {
        Objects.requireNonNull(text, "text");
        if (!host) {
            return List.of(MessageFormat.format(text.translate(
                    "gdx.table.server_connection_endpoint"), endpoint));
        }
        String publicEndpoint = GdxFrontendScreen.lobbyPublicAddressEndpoint(
                endpoint, publicAddress);
        if (publicEndpoint.isBlank()) {
            publicEndpoint = text.translate(
                    "gdx.lobby.public_address_unavailable");
        }
        return List.of(
                MessageFormat.format(text.translate(
                        "gdx.table.private_connection_endpoint"), endpoint),
                MessageFormat.format(text.translate(
                        "gdx.table.public_connection_endpoint"),
                        publicEndpoint));
    }

    private void cancelPendingTableOpen(TableOpen pending) {
        pendingTableOpen = null;
        try {
            if (pending.table != null) pending.table.disposeFailedCreation();
        } catch (Throwable error) {
            LOGGER.log(Level.WARNING, "Could not release a cancelled GDX table opening", error);
        } finally {
            try {
                restoreFrontendInput();
                menu.resumeMusic();
            } finally {
                pending.openingBarrier.cancel(false);
            }
        }
    }

    void closeTable(CompletableFuture<Void> openingBarrier) {
        Gdx.app.postRunnable(() -> {
            TableOpen pending = pendingTableOpen;
            if (pending != null && pending.openingBarrier == openingBarrier) {
                cancelPendingTableOpen(pending);
                return;
            }
            TableOpen active = activeTableOpen;
            if (active == null || active.openingBarrier != openingBarrier || table != active.table) {
                openingBarrier.cancel(false);
                return;
            }
            CoronaPokerGdxTable expected = active.table;
            activeTableOpen = null;
            try {
                long closeStarted = System.nanoTime();
                boolean continueRequested = table.finalContinueRequested();
                boolean statsRequested = table.finalStatsRequested();
                boolean applicationExitRequested =
                        table.finalApplicationExitRequested();
                table = null;
                menu.refreshFeltFromSettings();
                restoreFrontendInput();
                menu.pokerVideoOverlay().restoreAfterTable();
                long menuReady = System.nanoTime();
                LobbySession completedLobby = lobby == active.owner ? active.owner : null;
                if (statsRequested && completedLobby != null) {
                    suspendFinalSummaryForStats(expected);
                    return;
                }
                if (completedLobby != null) {
                    if (continueRequested) {
                        menu.continueLastGameFromTable(completedLobby);
                    } else {
                        menu.returnFromTable(completedLobby);
                    }
                }
                // Menu and table deliberately share one persistent decoder.
                // Resuming the menu only changes ownership of the same stream:
                // there is no pause, seek or decoder replacement to expose an
                // audible discontinuity.
                menu.resumeMusic();
                long sessionClosed = System.nanoTime();
                System.out.printf(java.util.Locale.ROOT,
                        "GDX table close timings: menu=%.1f ms, session=%.1f ms%n",
                        (menuReady - closeStarted) / 1_000_000d,
                        (sessionClosed - menuReady) / 1_000_000d);
                if (applicationExitRequested) {
                    expected.dispose();
                    Gdx.app.exit();
                } else {
                    disposeTableAfterAudioHandoff(expected);
                }
            } finally {
                openingBarrier.cancel(false);
            }
        });
    }

    private void suspendFinalSummaryForStats(CoronaPokerGdxTable expected) {
        suspendedFinalTable = expected;
        expected.retainFinalSummary(
                () -> finishRetainedFinalSummary(expected, false, false),
                () -> showStatsFromRetainedFinalSummary(expected),
                () -> finishRetainedFinalSummary(expected, true, false),
                () -> finishRetainedFinalSummary(expected, false, true));
        expected.suspendRetainedFinalSummary();
        restoreFrontendInput();
        menu.openStatsFromTable(() -> restoreRetainedFinalSummary(expected));
        menu.resumeMusic();
    }

    private void showStatsFromRetainedFinalSummary(
            CoronaPokerGdxTable expected) {
        if (table != expected) return;
        table = null;
        suspendedFinalTable = expected;
        expected.suspendRetainedFinalSummary();
        restoreFrontendInput();
        menu.openStatsFromTable(() -> restoreRetainedFinalSummary(expected));
        menu.resumeMusic();
    }

    private void restoreRetainedFinalSummary(CoronaPokerGdxTable expected) {
        if (suspendedFinalTable != expected) return;
        suspendedFinalTable = null;
        menu.suspendForTable(true);
        expected.resumeRetainedFinalSummary();
        table = expected;
        expected.resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
        Gdx.input.setInputProcessor(expected.inputProcessor());
    }

    private void finishRetainedFinalSummary(CoronaPokerGdxTable expected,
            boolean continueRequested, boolean applicationExitRequested) {
        if (table != expected && suspendedFinalTable != expected) return;
        table = null;
        suspendedFinalTable = null;
        restoreFrontendInput();
        menu.pokerVideoOverlay().restoreAfterTable();
        LobbySession completedLobby = lobby;
        if (completedLobby != null) {
            if (continueRequested) {
                menu.continueLastGameFromTable(completedLobby);
            } else {
                menu.returnFromTable(completedLobby);
            }
        }
        menu.resumeMusic();
        if (applicationExitRequested) {
            expected.dispose();
            Gdx.app.exit();
        } else {
            disposeTableAfterAudioHandoff(expected);
        }
    }

    private void disposeTableAfterAudioHandoff(
            CoronaPokerGdxTable retiredTable) {
        // The persistent background decoder belongs to the frontend and is not
        // disposed with the table. Defer the remaining OpenAL/resource cleanup
        // for two frames so it cannot starve the first clean menu frame.
        if (!retiredTables.add(retiredTable)) return;
        Gdx.app.postRunnable(() ->
                Gdx.app.postRunnable(() -> disposeRetiredTable(retiredTable)));
    }

    private void disposeRetiredTable(CoronaPokerGdxTable retiredTable) {
        if (retiredTables.remove(retiredTable)) retiredTable.dispose();
    }

    /**
     * Restores the persistent frontend through one scene boundary. Keeping the
     * processor installation and transient-state reset together prevents each
     * return route from subtly behaving differently.
     */
    private void restoreFrontendInput() {
        // Reapply the current window size before handing input back.
        menu.resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
        menu.reclaimAfterExternalScene();
        Gdx.input.setInputProcessor(menu);
    }

    boolean showLobbyNotice(LobbySession owner, GdxTableDialog request) {
        CoronaPokerGdxTable current = table != null ? table : suspendedFinalTable;
        if (owner != lobby || current == null) return false;
        current.showDialog(request);
        return true;
    }

    void showDialog(GdxTableDialog request) {
        Objects.requireNonNull(request, "request");
        LobbySession owner = lobby;
        Gdx.app.postRunnable(() -> {
            CoronaPokerGdxTable current = table != null ? table : suspendedFinalTable;
            if (owner != lobby || current == null) {
                request.dismiss();
            } else {
                current.showDialog(request);
            }
        });
    }

    private void processIdentityChanges() {
        List<IdentityTrustStore.IdentityChange> changes =
                identityTrust.drainIdentityChanges();
        for (IdentityTrustStore.IdentityChange change : changes) {
            String logLine = gameText.translate(change.previouslyVerified()
                    ? "gdx.identity_change.game_log_verified"
                    : "gdx.identity_change.game_log_unverified",
                    change.nickname());
            if (table != null) {
                gameLog.print(logLine);
            } else {
                pendingIdentityGameLogNotices.add(logLine);
            }
            if (requiresIdentityChangePopup(change)) {
                pendingIdentityPopups.add(change);
            }
        }

        if (pendingIdentityPopups.isEmpty()) return;
        CoronaPokerGdxTable current = table != null ? table : suspendedFinalTable;
        if (current != null) {
            IdentityTrustStore.IdentityChange change;
            while ((change = pendingIdentityPopups.poll()) != null) {
                current.showDialog(identityChangeDialog(change));
            }
        } else if (lobby != null && pendingTableOpen == null) {
            IdentityTrustStore.IdentityChange change;
            while ((change = pendingIdentityPopups.poll()) != null) {
                menu.showIdentityChangeNotice(change.nickname());
            }
        }
    }

    static boolean requiresIdentityChangePopup(
            IdentityTrustStore.IdentityChange change) {
        return Objects.requireNonNull(change, "change").previouslyVerified();
    }

    private GdxTableDialog identityChangeDialog(
            IdentityTrustStore.IdentityChange change) {
        return new GdxTableDialog(GdxTableDialog.Kind.INFO,
                gameText.translate("gdx.identity_change.title"),
                gameText.translate("gdx.identity_change.message",
                        change.nickname()),
                GameDialogSink.Icon.NONE, 1_020, 0, false, "",
                gameText.translate("ui.cerrar"));
    }

    private void flushPendingIdentityGameLogNotices() {
        if (pendingIdentityGameLogNotices.isEmpty()) return;
        pendingIdentityGameLogNotices.forEach(gameLog::print);
        pendingIdentityGameLogNotices.clear();
    }

    CompletionStage<Void> playGameOverAudio(
            GdxGameDecisionSink.GameOverAudioCue cue) {
        Objects.requireNonNull(cue, "cue");
        CompletableFuture<Void> result = new CompletableFuture<>();
        Gdx.app.postRunnable(() -> {
            CoronaPokerGdxTable current = table;
            if (current == null) {
                result.complete(null);
                return;
            }
            try {
                current.playGameOverAudio(cue).whenComplete(
                        (ignored, failure) -> {
                            if (failure == null) result.complete(null);
                            else result.completeExceptionally(failure);
                        });
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        });
        return result;
    }

    boolean gameOverCinematicsEnabled() {
        CoronaPokerGdxTable current = table;
        return current != null && current.gameOverCinematicsEnabled();
    }

    /** Replays one dealer-approved recovered action through the live table. */
    void submitTableCommand(com.tonikelope.coronapoker.table.TableCommand command) {
        Objects.requireNonNull(command, "command");
        CoronaPokerGdxTable current = table;
        if (current == null) {
            throw new IllegalStateException(
                    "No active GDX table can receive the recovered action");
        }
        current.submitExternal(command);
    }

    private void finishStartupIntro() {
        CoronaPokerGdxTable intro = startupIntro;
        boolean skipped = intro != null && intro.startupSequenceSkipped();
        startupIntro = null;
        if (intro != null) intro.dispose();
        if (menu != null) {
            if (skipped) menu.completeStartupReveal();
            else menu.beginStartupReveal();
            menu.resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
            var backupResult = GdxProfileBackupTransfer.Result.fromEnvironment();
            if (backupResult != null) menu.showProfileBackupResult(backupResult);
            restoreFrontendInput();
        }
    }

    @Override
    public void dispose() {
        if (framePacer != null) framePacer.close();
        if (displayChangeEvents != null) displayChangeEvents.close();
        JvmDeadlockWatchdog watchdog = deadlockWatchdog;
        deadlockWatchdog = null;
        if (watchdog != null) watchdog.close();
        // Release the native per-thread execution state before any resource
        // teardown can fail. Windows also clears it automatically if this
        // process terminates abnormally.
        if (screenWakeLock != null) screenWakeLock.close();
        screenWakeLock = null;
        // The loop can stop before either audio handoff runnable has executed.
        for (CoronaPokerGdxTable retiredTable : List.copyOf(retiredTables)) {
            try {
                disposeRetiredTable(retiredTable);
            } catch (RuntimeException error) {
                LOGGER.log(Level.WARNING, "Could not release a retired GDX table", error);
            }
        }
        CoronaPokerGdxTable intro = startupIntro;
        startupIntro = null;
        if (intro != null) intro.dispose();
        CoronaPokerGdxTable current = table;
        table = null;
        TableOpen active = activeTableOpen;
        activeTableOpen = null;
        try {
            if (current != null) current.dispose();
        } finally {
            if (active != null) active.openingBarrier.cancel(false);
        }
        TableOpen pending = pendingTableOpen;
        pendingTableOpen = null;
        if (pending != null) {
            try {
                if (pending.table != null) pending.table.disposeFailedCreation();
            } finally {
                pending.openingBarrier.cancel(false);
            }
        }
        CoronaPokerGdxTable suspended = suspendedFinalTable;
        suspendedFinalTable = null;
        if (suspended != null && suspended != current) suspended.dispose();
        if (allInFireShader != null) allInFireShader.dispose();
        if (rackBatch != null) rackBatch.dispose();
        if (menu != null) {
            menu.dispose();
            menu = null;
        }
        ACTIVE.compareAndSet(this, null);
    }

    private static final class TableOpen {

        private Supplier<CoronaPokerGdxTable> factory;
        private CoronaPokerGdxTable table;
        private boolean logReady;
        private final LobbySession owner;
        private final CompletableFuture<Void> openingBarrier;
        private final BooleanSupplier cancelled;
        private boolean creationComplete;
        private int handoffStep;
        private GdxOpeningTiming timing = new GdxOpeningTiming();

        private TableOpen(Supplier<CoronaPokerGdxTable> factory, LobbySession owner,
                CompletableFuture<Void> openingBarrier, BooleanSupplier cancelled) {
            this.factory = factory;
            this.owner = owner;
            this.openingBarrier = openingBarrier;
            this.cancelled = cancelled;
        }
    }
}
