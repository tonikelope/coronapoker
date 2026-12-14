package com.tonikelope.coronaupdater;

import java.io.IOException;
import java.io.BufferedOutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.util.function.Consumer;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/** Shared download handling. Progress is a percentage, or -1 if the length is unknown. */
public final class UpdateDownload {
    private UpdateDownload() {}

    public static URI release(String version) {
        String asset = ReleaseArtifact.jarName(version, System.getProperty("os.name", ""),
                System.getProperty("os.arch", ""));
        return URI.create("https://github.com/tonikelope/coronapoker/releases/download/v" + version + "/" + asset);
    }

    public static void fetch(URI uri, Path output, BooleanSupplier cancelled, IntConsumer progress,
            Consumer<HttpURLConnection> active) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        active.accept(connection);
        try {
            connection.setRequestProperty("User-Agent", "CoronaPoker-Updater");
            connection.setUseCaches(false);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(30_000);
            if (cancelled.getAsBoolean()) return;
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new UpdateProblem("downloadFailed", "HTTP " + code);
            try (var in = connection.getInputStream();
                    var file = new BufferedOutputStream(Files.newOutputStream(output))) {
                copy(in, file, connection.getContentLengthLong(), cancelled, progress);
            }
        } finally {
            active.accept(null);
            connection.disconnect();
        }
    }

    public static void verifyMod(Path file) throws IOException {
        // Encrypted MODs need zip4j in the installer. Validate the container signature here.
        try (var stream = Files.newInputStream(file)) {
            if (stream.read() != 'P' || stream.read() != 'K' || stream.read() != 3 || stream.read() != 4) {
                throw new UpdateProblem("invalid", "Invalid MOD archive");
            }
        }
    }

    static void copy(InputStream input, OutputStream output, long length,
            BooleanSupplier cancelled, IntConsumer progress) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long received = 0;
        int previous = length > 0 ? 0 : -1;
        progress.accept(previous);
        while (!cancelled.getAsBoolean()) {
            int read = input.read(buffer);
            if (read < 0) break;
            if (cancelled.getAsBoolean()) return;
            output.write(buffer, 0, read);
            received += read;
            if (length > 0) {
                int percent = (int) Math.min(99, 100.0 * received / length);
                if (percent > previous) {
                    progress.accept(percent);
                    previous = percent;
                }
            }
        }
        if (cancelled.getAsBoolean()) return;
        if (length >= 0 && received != length) {
            throw new UpdateProblem("invalid", "Incomplete download: got " + received + " of " + length + " bytes");
        }
        progress.accept(100);
    }

    public static void verifyGame(Path file, String expectedVersion) throws IOException {
        try (JarFile jar = new JarFile(file.toFile())) {
            Manifest manifest = jar.getManifest();
            String main = manifest == null ? null
                    : manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
            if (main == null || jar.getJarEntry(main.replace('.', '/') + ".class") == null) {
                throw new UpdateProblem("invalid", "The downloaded file is not a runnable game JAR");
            }
            var metadata = jar.getJarEntry("META-INF/coronapoker-version.properties");
            if (metadata != null) {
                java.util.Properties version = new java.util.Properties();
                try (var in = jar.getInputStream(metadata)) {
                    version.load(in);
                }
                if (!expectedVersion.equals(version.getProperty("version", "").trim())) {
                    throw new UpdateProblem("invalid", "Unexpected CoronaPoker version in the downloaded JAR");
                }
            }
        } catch (java.util.zip.ZipException corrupt) {
            throw new UpdateProblem("invalid", "Invalid game archive", null, corrupt);
        }
    }
}
