package com.tonikelope.coronapoker.core;

import java.io.IOException;
import java.nio.file.StandardCopyOption;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Prepares the bundled installer and keeps the previous handoff API for callers without a progress UI. */
public final class UpdaterService implements ApplicationService {

    public record Request(String version, Path currentJar, Path newJar,
            Path javaExecutable, boolean spanish) {

        public Request {
            if (version == null || version.isBlank()) {
                throw new IllegalArgumentException("version is required");
            }
            Objects.requireNonNull(currentJar, "currentJar");
            Objects.requireNonNull(newJar, "newJar");
            Objects.requireNonNull(javaExecutable, "javaExecutable");
        }
    }

    public record ModRequest(Path modDirectory, String version,
            Path currentJar, URI downloadUri, String password,
            Path javaExecutable, boolean spanish) {

        public ModRequest {
            Objects.requireNonNull(modDirectory, "modDirectory");
            if (version == null || version.isBlank()) {
                throw new IllegalArgumentException("version is required");
            }
            Objects.requireNonNull(currentJar, "currentJar");
            Objects.requireNonNull(downloadUri, "downloadUri");
            if (!"http".equalsIgnoreCase(downloadUri.getScheme())
                    && !"https".equalsIgnoreCase(downloadUri.getScheme())) {
                throw new IllegalArgumentException(
                        "MOD download URI must use HTTP or HTTPS");
            }
            password = password == null ? "" : password;
            Objects.requireNonNull(javaExecutable, "javaExecutable");
        }
    }

    @FunctionalInterface
    public interface Downloader {

        Path download() throws Exception;
    }

    @FunctionalInterface
    public interface Launcher {

        void launch(List<String> command) throws Exception;
    }

    private final Downloader downloader;
    private final Launcher launcher;
    private boolean started;
    private boolean closed;

    public UpdaterService(Downloader downloader, Launcher launcher) {
        this.downloader = Objects.requireNonNull(downloader, "downloader");
        this.launcher = Objects.requireNonNull(launcher, "launcher");
    }

    public static UpdaterService production(Path directory) {
        return new UpdaterService(() -> extractInstaller(directory),
                command -> new ProcessBuilder(command).start());
    }

    static Path extractInstaller(Path directory) throws IOException {
        Files.createDirectories(directory);
        Path jar = directory.resolve("coronaupdater.jar");
        Path staged = Files.createTempFile(directory, "installer-", ".part");
        try (var source = UpdaterService.class.getResourceAsStream("/updater/coronaupdater.jar")) {
            if (source == null) throw new IOException("Missing embedded updater");
            Files.copy(source, staged, StandardCopyOption.REPLACE_EXISTING);
            if (!Files.isRegularFile(jar) || Files.mismatch(staged, jar) != -1) {
                Files.move(staged, jar, StandardCopyOption.REPLACE_EXISTING);
            }
            return jar;
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    public synchronized UpdateTransfer prepare(Request request, String language) {
        ensureStarted();
        return new UpdateTransfer(request.javaExecutable(), request.newJar(),
                List.of(request.version(), request.currentJar().toString(), request.newJar().toString()),
                null, language, downloader);
    }

    public synchronized UpdateTransfer prepare(ModRequest request, String language) {
        ensureStarted();
        return new UpdateTransfer(request.javaExecutable(), request.modDirectory(),
                List.of(request.modDirectory().toString().replace('\\', '/'), request.version(),
                        request.currentJar().toString(), request.downloadUri().toString(), request.password()),
                request.downloadUri(), language, downloader);
    }

    @Override
    public synchronized void start() {
        if (started) {
            return;
        }
        if (closed) {
            throw new IllegalStateException("Updater service is closed");
        }
        started = true;
    }

    /** Performs the characterized blocking handoff; callers must run off the UI thread. */
    public boolean handoff(Request request) throws Exception {
        synchronized (this) {
            ensureStarted();
        }
        Path updater = downloader.download();
        if (updater == null) {
            return false;
        }
        List<String> command = new ArrayList<>(List.of(
                request.javaExecutable().toString(), "-jar", updater.toString(),
                request.version(), request.currentJar().toString(), request.newJar().toString()));
        if (request.spanish()) {
            command.add("¡Santiago y cierra, España!");
        }
        launcher.launch(List.copyOf(command));
        return true;
    }

    /** Hands a MOD package to the same external updater used by the classic client. */
    public boolean handoff(ModRequest request) throws Exception {
        synchronized (this) {
            ensureStarted();
        }
        Path updater = downloader.download();
        if (updater == null) {
            return false;
        }
        String modDirectory = request.modDirectory().toAbsolutePath()
                .normalize().toString().replace('\\', '/');
        List<String> command = new ArrayList<>(List.of(
                request.javaExecutable().toString(), "-jar", updater.toString(),
                modDirectory, request.version(),
                request.currentJar().toString(), request.downloadUri().toString(),
                request.password()));
        if (request.spanish()) {
            command.add("¡Santiago y cierra, España!");
        }
        launcher.launch(List.copyOf(command));
        return true;
    }

    @Override
    public synchronized void close() {
        closed = true;
    }

    private void ensureStarted() {
        if (!started) {
            throw new IllegalStateException("Updater service has not started");
        }
        if (closed) {
            throw new IllegalStateException("Updater service is closed");
        }
    }
}
