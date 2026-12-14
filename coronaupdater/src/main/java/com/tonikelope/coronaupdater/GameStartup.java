package com.tonikelope.coronaupdater;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Observes the native launcher or portable JVM until the game reports its first menu frame. */
final class GameStartup {

    private static final Logger LOG = Logger.getLogger(GameStartup.class.getName());
    static final String READY_ENV = "CORONAPOKER_UPDATE_READY_FILE_V1";
    static final String READY_ATTRIBUTE = "CoronaPoker-Startup-Confirmation";
    private static final String GDX_MAIN = "com.tonikelope.coronapoker.gdx.GdxLauncher";
    private static final Duration STARTUP_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration LEGACY_CHECK = Duration.ofSeconds(12);

    private GameStartup() {
    }

    static boolean check(Path jar) throws IOException {
        return check(jar, Path.of(System.getProperty("user.home"), ".coronapoker", "Debug"));
    }

    static boolean check(Path jar, Path debugDirectory) throws IOException {
        Files.createDirectories(debugDirectory);
        Path log = Files.createTempFile(debugDirectory, "coronapoker_update_", ".log");
        Path markerDirectory = null;
        Path marker = null;
        Process process = null;
        try {
            Manifest manifest;
            try (JarFile game = new JarFile(jar.toFile())) {
                manifest = game.getManifest();
            }
            Attributes attributes = manifest == null ? new Attributes() : manifest.getMainAttributes();
            boolean confirmsStartup = "1".equals(attributes.getValue(READY_ATTRIBUTE));
            ProcessBuilder launcher = CoronaPokerRelauncher.applicationProcess(jar,
                    GDX_MAIN.equals(attributes.getValue(Attributes.Name.MAIN_CLASS)));
            launcher.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
            launcher.environment().remove(READY_ENV);
            if (confirmsStartup) {
                markerDirectory = Files.createTempDirectory("coronapoker-startup-");
                marker = markerDirectory.resolve("ready");
                launcher.environment().put(READY_ENV, marker.toString());
            }
            report(log, "Starting " + jar + " using " + launcher.command().get(0));
            process = launcher.start();
            boolean confirmed = await(process, marker, confirmsStartup ? STARTUP_TIMEOUT : LEGACY_CHECK);
            report(log, confirmed ? "Main menu confirmed" : "Legacy startup unconfirmed; previous JAR retained");
            return confirmed;
        } catch (IOException | InterruptedException | RuntimeException failure) {
            try {
                stop(process);
            } catch (InterruptedException stoppedWaiting) {
                failure.addSuppressed(stoppedWaiting);
                Thread.currentThread().interrupt();
            } catch (RuntimeException couldNotStop) {
                failure.addSuppressed(couldNotStop);
            }
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            report(log, "Startup failed: " + failure);
            throw new UpdateProblem("log", failure.getMessage() + "\nLog: " + log, log, failure);
        } finally {
            try {
                if (marker != null) Files.deleteIfExists(marker);
                if (markerDirectory != null) Files.deleteIfExists(markerDirectory);
            } catch (IOException | SecurityException cleanupFailure) {
                LOG.log(Level.WARNING, "Could not remove temporary startup marker", cleanupFailure);
            }
        }
    }

    static boolean await(Process process, Path ready, Duration timeout)
            throws IOException, InterruptedException {
        if (ready == null) {
            if (process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS) && process.exitValue() != 0) {
                throw exited(process);
            }
            return false;
        }

        long deadline = System.nanoTime() + timeout.toNanos();
        do {
            if (Files.isRegularFile(ready)) return true;
            if (process.waitFor(50, TimeUnit.MILLISECONDS)) {
                if (Files.isRegularFile(ready)) return true;
                throw exited(process);
            }
        } while (System.nanoTime() - deadline < 0);
        if (Files.isRegularFile(ready)) return true;
        throw new IOException("CoronaPoker did not confirm startup within " + timeout.toSeconds() + " seconds");
    }

    private static IOException exited(Process process) {
        return new IOException("CoronaPoker exited before startup confirmation (exit code "
                + process.exitValue() + ")");
    }

    private static void stop(Process process) throws InterruptedException {
        if (process == null || !process.isAlive()) return;
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        process.waitFor(5, TimeUnit.SECONDS);
    }

    private static void report(Path log, String message) {
        try {
            Files.writeString(log, Instant.now() + " " + message + System.lineSeparator(),
                    StandardOpenOption.APPEND);
        } catch (IOException failure) {
            LOG.log(Level.WARNING, message, failure);
        }
    }
}
