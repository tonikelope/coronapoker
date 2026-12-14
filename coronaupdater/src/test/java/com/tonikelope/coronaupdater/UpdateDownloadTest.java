package com.tonikelope.coronaupdater;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class UpdateDownloadTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void progressIsBoundedEvenWhenTheServerSendsTinyFragments() throws IOException {
        byte[] source = new byte[600_000];
        new java.util.Random(19).nextBytes(source);
        var input = new ByteArrayInputStream(source) {
            @Override public int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(7, len));
            }
        };
        var sink = new ByteArrayOutputStream();
        var values = new ArrayList<Integer>();
        UpdateDownload.copy(input, sink, source.length, () -> false, values::add);
        assertArrayEquals(source, sink.toByteArray());
        assertEquals(101, values.size());
        for (int i = 0; i <= 100; i++) assertEquals(i, (int) values.get(i));
    }

    @Test public void unknownLengthAndCancellationDoNotShowFalseCompletion() throws IOException {
        var values = new ArrayList<Integer>();
        var source = new byte[90_000];
        UpdateDownload.copy(new ByteArrayInputStream(source), OutputStream.nullOutputStream(),
                -1, () -> false, values::add);
        assertEquals(List.of(-1, 100), values);
        values.clear();
        var sink = new ByteArrayOutputStream();
        UpdateDownload.copy(new ByteArrayInputStream(source), sink, source.length,
                () -> sink.size() > 0, values::add);
        assertTrue(sink.size() > 0 && sink.size() < source.length);
        assertFalse(values.contains(100));
    }

    @Test public void truncatedAndOverlongBodiesFailBeforeCompletion() {
        for (long size : new long[]{9, 100, 4_000_000_000L}) {
            var values = new ArrayList<Integer>();
            assertThrows(IOException.class, () -> UpdateDownload.copy(new ByteArrayInputStream(new byte[10]),
                    OutputStream.nullOutputStream(), size, () -> false, values::add));
            assertFalse(values.contains(100));
        }
    }

    @Test public void rejectWrongVersionAndNonRunnableArchivesBeforeReplacingTheGame() throws Exception {
        Path path = temporary.newFile().toPath();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(path))) {
            out.putNextEntry(new JarEntry("other"));
        }
        assertThrows(IOException.class, () -> UpdateDownload.verifyGame(path, "28.29"));
        var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, "example.Game");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            out.putNextEntry(new JarEntry("example/Game.class"));
            out.putNextEntry(new JarEntry("META-INF/coronapoker-version.properties"));
            out.write("version=28.29\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        assertThrows(IOException.class, () -> UpdateDownload.verifyGame(path, "28.30"));
        UpdateDownload.verifyGame(path, "28.29");
    }
}
