package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Graphics.DisplayMode;
import com.badlogic.gdx.Graphics.Monitor;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3WindowAdapter;
import com.tonikelope.coronapoker.core.CoronaPokerApplication;
import com.tonikelope.coronapoker.core.CoronaPokerBootstrap;
import com.tonikelope.coronapoker.core.DatabaseService;
import com.tonikelope.coronapoker.core.DevelopmentMode;
import com.tonikelope.coronapoker.core.NewGameSessionGateway;
import com.tonikelope.coronapoker.core.PreferencesService;
import com.tonikelope.coronapoker.core.RecoverableGameRepository;
import com.tonikelope.coronapoker.core.StatsSyncService;
import com.tonikelope.coronapoker.core.IdentityTrustStore;
import com.tonikelope.coronapoker.core.SqlIdentityTrustStore;
import com.tonikelope.coronapoker.core.network.NetworkLobbyGateway;
import com.tonikelope.coronapoker.CoreGameTableFactory;
import com.tonikelope.coronapoker.Crupier;
import com.tonikelope.coronapoker.StatsSync;
import com.tonikelope.coronapoker.core.game.ClasspathGameCinematicAssets;
import com.tonikelope.coronapoker.core.game.GameCinematicAssets;
import com.tonikelope.coronapoker.core.game.ModAwareGameCinematicAssets;
import com.tonikelope.coronapoker.core.media.ModMediaCatalog;
import java.io.IOException;
import java.util.Arrays;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Process entry point for the GDX frontend.
 *
 * It owns the shared process lifecycle and the single native GDX window. A
 * real table scene is mounted only after the shared core supplies its initial
 * authoritative snapshot.
 */
public final class GdxLauncher {

    private GdxLauncher() {
    }

    public static void main(String[] args) throws IOException {
        if (GdxMacFirstThread.relaunchIfRequired(args)) return;
        Path profile = GdxProfileBackup.profile();
        GdxApplicationShell.ExitRequest exit;
        try (var lock = GdxProfileBackup.lock(profile, true)) {
            exit = runApplication(args);
            if (exit != null) GdxDebugFile.close();
        }
        if (exit == null) return;

        var restart = exit.restart();
        var backup = exit.backup();
        if (backup != null) {
            var result = backup.importing() ? backup.run(profile, percent -> {})
                    : GdxProfileExportWindow.run(profile, backup);
            restart = GdxMacFirstThread.applicationProcess(args);
            result.writeTo(restart);
        }
        restart.start();
    }

    private static GdxApplicationShell.ExitRequest runApplication(String[] args) {
        Path debugFile = GdxDebugFile.install();
        Logger.getLogger(GdxLauncher.class.getName()).log(Level.INFO,
                "GDX debug log: {0}", debugFile);
        CoronaPokerApplication application = CoronaPokerBootstrap.createApplication();
        if (DevelopmentMode.ENABLED) {
            Logger.getLogger(GdxLauncher.class.getName()).log(Level.INFO,
                    "GDX DEV_MODE isolated database: {0}",
                    application.service(DatabaseService.class).databaseLocation());
        }
        try {
            application.start();
            application.menuReady();
            return launchWindow(args, application);
        } catch (Throwable failure) {
            application.fail(failure);
            if (failure instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }
            if (failure instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("GDX frontend failed", failure);
        } finally {
            application.close();
        }
    }

    private static GdxApplicationShell.ExitRequest launchWindow(String[] args,
            CoronaPokerApplication application) {
        boolean silent = java.util.Arrays.stream(args)
                .anyMatch("--silent"::equalsIgnoreCase);
        if (silent) {
            System.setProperty("coronapoker.gdx.silent", "true");
        }
        PreferencesService preferences = application.service(PreferencesService.class);
        GdxWindowMode windowMode = GdxWindowMode.requested(args,
                preferences.properties());
        GdxDisplayModeController.rememberFullscreenMode(
                windowMode == GdxWindowMode.WINDOWED
                        ? GdxWindowMode.configured(preferences.properties())
                        : windowMode);
        ModMediaCatalog modMedia = GdxGamePresentationSettings.discoverInstalledMod();
        GdxGamePresentationSettings presentationSettings =
                new GdxGamePresentationSettings(preferences, modMedia);
        configureModSounds(modMedia, presentationSettings.language());
        Monitor requestedMonitor = requestedMonitor(args);
        Monitor targetMonitor = requestedMonitor == null
                ? Lwjgl3ApplicationConfiguration.getPrimaryMonitor()
                : requestedMonitor;
        DisplayMode display = Lwjgl3ApplicationConfiguration.getDisplayMode(
                targetMonitor);
        boolean wayland = GdxDisplayModeController.isWayland();
        Lwjgl3ApplicationConfiguration config = new Lwjgl3ApplicationConfiguration();
        config.setTitle("CoronaPoker // GDX");
        // --silent starts the shared master control muted, but keeps the audio
        // backend available so the in-game volume button can re-enable it.
        // Request more voices than LWJGL's default 16 for overlapping chip contacts.
        config.setAudioConfig(256, 512, 9);
        config.useVsync(presentationSettings.vsyncEnabled());
        // The foreground cap paces the render loop independently from VSync.
        // "Monitor refresh" resolves to this initial display rate; when
        // VSync is enabled the software ceiling sits one FPS above it so the
        // two clocks do not compete. The shell follows monitor changes live.
        config.setForegroundFPS(presentationSettings.effectiveFrameRateLimit(
                display.refreshRate));
        config.setIdleFPS(30);
        // The live shuffle draws solid cards against the table camera.
        config.setBackBufferConfig(8, 8, 8, 8, 24, 0,
                presentationSettings.requestedMsaaSamples());
        if (!wayland) config.setWindowIcon("images/corona_poker_16.png");
        if (windowMode == GdxWindowMode.WINDOWED) {
            config.setDecorated(true);
            config.setResizable(true);
            config.setWindowedMode(1600, 900);
            if (!wayland && requestedMonitor != null) {
                int x = requestedMonitor.virtualX
                        + Math.max(0, (display.width - 1600) / 2);
                int y = requestedMonitor.virtualY
                        + Math.max(0, (display.height - 900) / 2);
                config.setWindowPosition(x, y);
            }
        } else if (!wayland && windowMode == GdxWindowMode.BORDERLESS) {
            config.setDecorated(false);
            config.setResizable(false);
            config.setWindowedMode(display.width, display.height);
            config.setWindowPosition(targetMonitor.virtualX,
                    targetMonitor.virtualY);
        } else {
            // On Wayland both fullscreen preferences use compositor fullscreen.
            config.setFullscreenMode(display);
        }
        System.setProperty("coronapoker.gdx.activeWindowMode",
                windowMode.persistedValue());

        GdxGameText gameText = new GdxGameText(presentationSettings.interfaceLanguage());
        DatabaseService database = application.service(DatabaseService.class);
        GdxGameLogSink gameLog = new GdxGameLogSink(
                Path.of(database.databaseLocation()));
        GameCinematicAssets bundledCinematics =
                new ClasspathGameCinematicAssets("cinematics/allin");
        GameCinematicAssets cinematics = modMedia.installed()
                ? new ModAwareGameCinematicAssets(modMedia, bundledCinematics,
                        Arrays.stream(Crupier.ALLIN_CINEMATICS.getValue())
                                .map(entry -> (String) entry[0]).toList())
                : bundledCinematics;
        StatsSyncService statsSync = new StatsSyncService(database,
                () -> Boolean.parseBoolean(preferences.properties()
                        .getProperty("sync_stats_exclude_private", "true")),
                () -> Boolean.parseBoolean(preferences.properties()
                        .getProperty("sync_stats_exclude_nicks_enabled",
                                "false"))
                        ? StatsSync.parseExcludedNicks(preferences.properties()
                                .getProperty("sync_stats_exclude_nicks", ""))
                        : java.util.Set.of());
        IdentityTrustStore identityTrust = new SqlIdentityTrustStore(database);
        CoreGameTableFactory gameTables = new CoreGameTableFactory(
                database, gameText, gameLog,
                new GdxGameDialogSink(gameText, preferences),
                new GdxGameDecisionSink(gameText,
                        () -> GdxSettingsContract.straddleOnTimeout(
                                preferences.properties())),
                presentationSettings, cinematics, modMedia.installed(),
                preferences.properties(), identityTrust);
        RecoverableGameRepository recoverableGames
                = new RecoverableGameRepository(
                        database);
        try (NetworkLobbyGateway lobbyGateway
                = NetworkLobbyGateway.forCurrentUser(gameTables,
                        recoverableGames, identityTrust,
                        () -> GdxStatsSyncSettings.receive(
                                preferences.properties()),
                        () -> GdxStatsSyncSettings.share(
                                preferences.properties()),
                        statsSync)) {
            NewGameSessionGateway sessions = lobbyGateway;
            GdxApplicationShell shell = new GdxApplicationShell(
                    args, display.refreshRate, application, sessions, gameLog,
                    presentationSettings, gameText, language -> {
                        gameText.setLanguage(language);
                        configureModSounds(modMedia, presentationSettings.language());
                    }, identityTrust);
            config.setWindowListener(new Lwjgl3WindowAdapter() {
                @Override
                public void focusGained() {
                    shell.requestMonitorRefresh();
                }

                @Override
                public boolean closeRequested() {
                    return shell.requestWindowClose();
                }
            });
            new Lwjgl3Application(shell, config);
            return shell.exitRequest();
        }
    }

    private static void configureModSounds(ModMediaCatalog mod, String language) {
        if (!mod.installed()) return;
        String selected = Crupier.ALLIN_SOUNDS.containsKey(language)
                ? language : "es";
        Crupier.ALLIN_SOUNDS_MOD = mod.soundCategory(selected, "allin",
                Crupier.ALLIN_SOUNDS.get(selected));
        Crupier.FOLD_SOUNDS_MOD = mod.soundCategory(selected, "fold",
                Crupier.FOLD_SOUNDS.get(selected));
        Crupier.SHOWDOWN_SOUNDS_MOD = mod.soundCategory(selected, "showdown",
                Crupier.SHOWDOWN_SOUNDS.get(selected));
        Crupier.LOSER_SOUNDS_MOD = mod.soundCategory(selected, "loser",
                Crupier.LOSER_SOUNDS.get(selected));
        Crupier.WINNER_SOUNDS_MOD = mod.soundCategory(selected, "winner",
                Crupier.WINNER_SOUNDS.get(selected));
    }

    private static Monitor requestedMonitor(String[] args) {
        for (String argument : args) {
            if (!argument.regionMatches(true, 0, "--monitor=", 0, 10)) {
                continue;
            }
            int requested;
            try {
                requested = Integer.parseInt(argument.substring(10));
            } catch (NumberFormatException failure) {
                throw new IllegalArgumentException(
                        "El monitor debe indicarse como --monitor=1, --monitor=2, ...",
                        failure);
            }
            Monitor[] monitors = Lwjgl3ApplicationConfiguration.getMonitors();
            if (requested < 1 || requested > monitors.length) {
                throw new IllegalArgumentException("Monitor " + requested
                        + " no disponible. Detectados: " + monitors.length);
            }
            return monitors[requested - 1];
        }
        return null;
    }
}
