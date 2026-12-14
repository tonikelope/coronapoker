package com.tonikelope.coronaupdater;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/** Shared download handling. Progress is a percentage, or -1 if the length is unknown. */
final class UpdateDownload {
    private UpdateDownload() {}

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
            throw new IOException("Incomplete download: got " + received + " of " + length + " bytes");
        }
        progress.accept(100);
    }

    static void verifyGame(Path file, String expectedVersion) throws IOException {
        try (JarFile jar = new JarFile(file.toFile())) {
            Manifest manifest = jar.getManifest();
            String main = manifest == null ? null
                    : manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
            if (main == null || jar.getJarEntry(main.replace('.', '/') + ".class") == null) {
                throw new IOException("The downloaded file is not a runnable game JAR");
            }
            var metadata = jar.getJarEntry("META-INF/coronapoker-version.properties");
            if (metadata != null) {
                java.util.Properties version = new java.util.Properties();
                try (var in = jar.getInputStream(metadata)) {
                    version.load(in);
                }
                if (!expectedVersion.equals(version.getProperty("version", "").trim())) {
                    throw new IOException("Unexpected CoronaPoker version in the downloaded JAR");
                }
            }
        }
    }
}
