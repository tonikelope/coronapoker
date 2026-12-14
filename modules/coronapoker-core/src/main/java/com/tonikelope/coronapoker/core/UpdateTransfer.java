package com.tonikelope.coronapoker.core;

import com.tonikelope.coronaupdater.UpdateDownload;
import com.tonikelope.coronaupdater.UpdateText;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** A single in-game download. Only the acknowledged installer may take ownership of the file. */
public final class UpdateTransfer {
    private enum State { READY, RUNNING, CANCELLED, APPLYING, FAILED }

    private final Path java;
    private final Path destination;
    private final List<String> arguments;
    private final URI mod;
    private final UpdaterService.Downloader installer;
    private final UpdateText text;
    private final AtomicReference<State> state = new AtomicReference<>(State.READY);
    private volatile int percent = -1;
    private volatile HttpURLConnection connection;

    UpdateTransfer(Path java, Path destination, List<String> arguments, URI mod,
            String language, UpdaterService.Downloader installer) {
        this.java = java;
        this.destination = destination.toAbsolutePath().normalize();
        this.arguments = List.copyOf(arguments);
        this.mod = mod;
        this.text = new UpdateText(language);
        this.installer = installer;
    }

    public int percent() { return percent; }
    public boolean cancelled() { return state.get() == State.CANCELLED; }
    public boolean canCancel() { return state.get() == State.RUNNING || state.get() == State.READY; }
    public String status() {
        if (percent == 100) return text.get("restarting");
        return text.get(mod == null ? "updating" : "updatingMod") + " " + arguments.get(mod == null ? 0 : 1);
    }

    public String error(Throwable failure) {
        return text.describe(failure, percent == 100 ? "installFailed" : "downloadFailed");
    }

    public void cancel() {
        if (!state.compareAndSet(State.READY, State.CANCELLED)
                && !state.compareAndSet(State.RUNNING, State.CANCELLED)) return;
        HttpURLConnection active = connection;
        if (active != null) {
            Thread disconnect = new Thread(active::disconnect, "CoronaPoker-Update-Cancel");
            disconnect.setDaemon(true);
            disconnect.start();
        }
    }

    /** Called on a worker. Cancellation never touches the current JAR or MOD. */
    public boolean run() throws Exception {
        if (!state.compareAndSet(State.READY, State.RUNNING)) return false;
        Path file = null;
        boolean handedOff = false;
        try {
            file = Files.createTempFile(destination.getParent(), "coronapoker-update-", ".part");
            URI source = mod != null ? mod : UpdateDownload.release(arguments.get(0));
            try {
                UpdateDownload.fetch(source, file, this::cancelled,
                        value -> percent = value, active -> connection = active);
            } catch (IOException | RuntimeException failure) {
                // disconnect() can race the JDK's HTTP response parsing. Only a
                // user cancellation may suppress the resulting transport error.
                if (cancelled()) return false;
                throw failure;
            }
            if (cancelled()) return false;
            if (mod == null) UpdateDownload.verifyGame(file, arguments.get(0));
            else UpdateDownload.verifyMod(file);
            if (cancelled()) return false;
            handedOff = launch(installer.download(), file);
            return handedOff;
        } finally {
            if (!handedOff) {
                state.compareAndSet(State.RUNNING, State.FAILED);
                state.compareAndSet(State.APPLYING, State.FAILED);
                if (file != null) Files.deleteIfExists(file);
            }
        }
    }

    private boolean launch(Path jar, Path file) throws Exception {
        if (cancelled()) return false;
        Process process = new ProcessBuilder(java.toString(), "-jar", jar.toString(), "--apply")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        boolean committed = false;
        try {
            // Neither MOD credentials nor the download URL go on the process command line.
            DataOutputStream request = new DataOutputStream(process.getOutputStream());
            request.writeLong(ProcessHandle.current().pid());
            request.writeUTF(text.language());
            request.writeUTF(file.toString());
            request.writeBoolean(mod != null);
            for (String arg : arguments) request.writeUTF(arg);
            request.flush();
            BufferedReader response = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.US_ASCII));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!response.ready()) {
                if (cancelled()) return false;
                if (!process.isAlive() || System.nanoTime() - deadline >= 0) {
                    throw new IOException("Installer did not acknowledge the update");
                }
                Thread.sleep(25L);
            }
            if (!"CORONAPOKER-READY-1".equals(response.readLine())) {
                throw new IOException("Unexpected updater response");
            }
            if (!state.compareAndSet(State.RUNNING, State.APPLYING)) return false;
            request.writeByte(1);
            request.flush();
            committed = true;
            return true;
        } finally {
            if (!committed) process.destroyForcibly();
        }
    }
}
