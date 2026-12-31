/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter;
import org.cef.CefApp;
import org.cef.CefApp.CefAppState;
import org.cef.CefClient;
import org.cef.CefSettings;

/** Process-owned Chromium runtime. Each surface owns its own client and browser. */
final class PokerChromium {

    private static final Logger LOG = Logger.getLogger(PokerChromium.class.getName());
    private static final String VERSION = "152.0.6";
    private static final CopyOnWriteArrayList<Consumer<CefAppState>> LISTENERS =
            new CopyOnWriteArrayList<>();
    private static CefApp app;
    private static volatile String locale = "en-US";
    private static PokerVideoChromiumLog chromiumLog;
    private static boolean shuttingDown;
    private static int openClients;

    private PokerChromium() { }

    static void useLanguage(String language) {
        locale = browserLocale(language);
    }

    static String browserLocale(String language) {
        String tag = GdxGameText.resolveLanguage(language);
        return switch (tag) {
            case "es" -> "es-ES";
            case "en" -> "en-US";
            default -> tag;
        };
    }

    // CEF 152 on Windows can stall unbuffered YouTube seeks when a foreign
    // renderer locale is forced. Retain the native locale where possible.
    // Page translations, number formats and YouTube controls use the game tag.
    static String startupLocale(String os, String gameTag, Locale display) {
        if (!os.startsWith("Windows") || gameTag.equals("es-ES") || gameTag.equals("en-US")) {
            return gameTag;
        }
        // This distribution has no Gaelic or Galician Chromium language pack.
        if (!gameTag.equals("gd-GB") && !gameTag.equals("gl-ES")
                && gameTag.equalsIgnoreCase(display.stripExtensions().toLanguageTag())) {
            return gameTag;
        }
        return "en-US";
    }

    static String preferredLanguages(String tag) {
        String base = Locale.forLanguageTag(tag).getLanguage();
        return tag.equals(base) ? tag : tag + "," + base;
    }

    static boolean available() {
        return PokerVideoPlatformSupport.isAvailable()
                && PokerVideoPlatformSupport.hasBrowserDisplay(
                        System.getProperty("os.name", ""), System.getenv("DISPLAY"));
    }

    static synchronized CefClient createClient(Consumer<CefAppState> listener)
            throws Exception {
        if (shuttingDown || !available()) {
            throw new IllegalStateException("Chromium is unavailable");
        }
        if (listener != null) LISTENERS.add(listener);
        try {
            if (app == null) initialize();
            CefClient client = app.createClient();
            openClients++;
            return client;
        } catch (Exception | LinkageError failure) {
            if (listener != null) LISTENERS.remove(listener);
            throw failure;
        }
    }

    static void removeListener(Consumer<CefAppState> listener) {
        LISTENERS.remove(listener);
    }

    static void disposeClient(CefClient client) {
        try {
            client.dispose();
        } finally {
            synchronized (PokerChromium.class) {
                openClients--;
                if (shuttingDown && openClients == 0) disposeApp();
            }
        }
    }

    private static void initialize() throws Exception {
        String os = System.getProperty("os.name", "");
        Path directory = dataDirectory(os);
        Path cache = Files.createDirectories(directory.resolve("cache"));
        Path logs = Files.createDirectories(directory.resolve("logs"));
        Path nativeLog = logs.resolve("poker-video-cef.log").toAbsolutePath();

        CefAppBuilder builder = new CefAppBuilder();
        builder.setInstallDir(directory.resolve("jcef-" + VERSION).toFile());
        builder.addJcefArgs("--use-alloy-style", "--autoplay-policy=no-user-gesture-required");
        builder.getJcefArgs().addAll(PokerVideoPlatformSupport.browserArguments(os));
        boolean softwareDecode = Boolean.getBoolean("coronapoker.video.softwareDecode");
        if (softwareDecode) builder.addJcefArgs("--disable-accelerated-video-decode");
        if (Boolean.getBoolean("coronapoker.video.silentOutput")) builder.addJcefArgs("--mute-audio");
        CefSettings settings = builder.getCefSettings();
        // Chromium can retain the first profile language across launches.
        // Set both the UI locale and web language at startup, before any renderer exists.
        String tag = startupLocale(os, locale, Locale.getDefault(Locale.Category.DISPLAY));
        settings.locale = tag;
        builder.addJcefArgs("--accept-lang=" + preferredLanguages(tag));
        settings.windowless_rendering_enabled = true;
        settings.root_cache_path = cache.toAbsolutePath().toString();
        settings.cache_path = "";
        settings.log_file = nativeLog.toString();
        settings.log_severity = CefSettings.LogSeverity.LOGSEVERITY_WARNING;
        settings.background_color = settings.new ColorType(255, 5, 8, 12);
        builder.setAppHandler(new MavenCefAppHandlerAdapter() {
            @Override public void stateHasChanged(CefAppState state) {
                for (Consumer<CefAppState> listener : LISTENERS) listener.accept(state);
            }
        });

        LOG.log(Level.INFO, "CoronaPoker Chromium start | {0} | OS {1} {2} | softwareDecode={3} | native log={4} | locale={5}",
                new Object[]{PokerVideoPlatformSupport.NATIVES_VERSION, os,
                    System.getProperty("os.version"), softwareDecode, nativeLog, settings.locale});
        PokerVideoChromiumLog log = new PokerVideoChromiumLog(nativeLog);
        try {
            app = builder.build();
            chromiumLog = log;
        } catch (Exception | LinkageError failure) {
            log.close();
            throw failure;
        }
    }

    static synchronized void shutdown() {
        if (shuttingDown) return;
        shuttingDown = true;
        // Let each owner finish its browser callbacks before shutting down CEF.
        if (openClients == 0) disposeApp();
    }

    private static void disposeApp() {
        try {
            if (app != null) app.dispose();
        } finally {
            if (chromiumLog != null) chromiumLog.close();
            app = null;
            chromiumLog = null;
            LISTENERS.clear();
        }
    }

    private static Path dataDirectory(String osName) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData != null && !localAppData.isBlank()) {
                return Path.of(localAppData, "CoronaPoker", "jcef");
            }
        }
        if (os.contains("mac")) {
            return Path.of(System.getProperty("user.home"), "Library",
                    "Caches", "CoronaPoker", "jcef");
        }
        String xdg = System.getenv("XDG_CACHE_HOME");
        return xdg == null || xdg.isBlank()
                ? Path.of(System.getProperty("user.home"), ".cache", "coronapoker", "jcef")
                : Path.of(xdg, "coronapoker", "jcef");
    }
}
