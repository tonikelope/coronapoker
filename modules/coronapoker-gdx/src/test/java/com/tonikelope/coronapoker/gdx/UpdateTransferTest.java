package com.tonikelope.coronapoker.gdx;

import com.sun.net.httpserver.HttpServer;
import com.tonikelope.coronapoker.core.UpdaterService;
import com.tonikelope.coronaupdater.UpdateText;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class UpdateTransferTest {
    @TempDir Path temp;

    @Test void theBundledInstallerAcceptsTheGameLanguageAndWaitsForExplicitApproval() throws Exception {
        Path staged = Files.createTempFile(temp, "coronapoker-update-", ".part");
        Path target = Files.writeString(temp.resolve("CoronaPoker.jar"), "original");
        Path cache = Files.createDirectory(temp.resolve("cache"));
        Path jar = cache.resolve("coronaupdater.jar");
        Files.writeString(jar, "stale");
        // Exercise the real packaged helper with a negative response. It must not install anything.
        try (var service = UpdaterService.production(cache)) {
            service.start();
            var method = UpdaterService.class.getDeclaredMethod("extractInstaller", Path.class);
            method.setAccessible(true);
            assertEquals(jar, method.invoke(null, cache));
            try (JarFile artifact = new JarFile(jar.toFile())) {
                assertNotNull(artifact.getEntry("com/tonikelope/coronaupdater/PreparedInstall.class"));
                assertNotNull(artifact.getEntry("updater/ja-JP.properties"));
                assertNotNull(artifact.getEntry("net/lingala/zip4j/ZipFile.class"));
            }
            Process helper = new ProcessBuilder(javaExecutable().toString(), "-jar",
                    jar.toString(), "--apply").redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try {
                var out = new java.io.DataOutputStream(helper.getOutputStream());
                out.writeLong(ProcessHandle.current().pid());
                out.writeUTF("fr-FR");
                out.writeUTF(staged.toString());
                out.writeBoolean(false);
                out.writeUTF("28.29");
                out.writeUTF(target.toString());
                out.writeUTF(target.toString());
                out.flush();
                var ready = new FutureTask<>(() -> helper.inputReader().readLine());
                new Thread(ready).start();
                assertEquals("CORONAPOKER-READY-1", ready.get(10, TimeUnit.SECONDS));
                out.writeByte(0);
                out.flush();
                assertTrue(helper.waitFor(10, TimeUnit.SECONDS));
                assertEquals(0, helper.exitValue());
                assertEquals("original", Files.readString(target));
                assertTrue(Files.exists(staged));
            } finally {
                helper.destroyForcibly();
            }
        }
    }

    @Test void aMissingInstallerDoesNotCloseTheGameOrKeepPartialDownloads() throws Exception {
        var server = localServer();
        var body = new java.io.ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(body)) {
            zip.putNextEntry(new ZipEntry("mod/mod.xml"));
            zip.write(65);
        }
        server.createContext("/mod", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, body.size());
                body.writeTo(exchange.getResponseBody());
            }
        });
        server.start();
        try (var service = new UpdaterService(() -> temp.resolve("missing.jar"), ignored -> fail())) {
            service.start();
            var transfer = service.prepare(request(server), "fr-FR");
            assertTrue(transfer.status().contains("Mise à jour"));
            assertThrows(IOException.class, transfer::run);
            assertFalse(transfer.cancelled());
            assertEquals(100, transfer.percent());
            assertNoPart();
        } finally {
            server.stop(0);
        }
    }

    @org.junit.jupiter.api.RepeatedTest(12)
    void cancellingWhileTheServerIsStreamingPreservesTheCurrentMod(
            org.junit.jupiter.api.RepetitionInfo run) throws Exception {
        var server = localServer();
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        server.createContext("/mod", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 4096);
                exchange.getResponseBody().write(new byte[2048]);
                exchange.getResponseBody().flush();
                started.countDown();
                try { release.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                exchange.getResponseBody().write(new byte[2048]);
            }
        });
        server.start();
        try (var service = new UpdaterService(() -> { throw new AssertionError(); }, ignored -> fail())) {
            service.start();
            Path mod = Files.createDirectory(temp.resolve("mod"));
            Path original = Files.writeString(mod.resolve("mod.xml"), "original");
            var transfer = service.prepare(request(server), "pt-PT");
            FutureTask<Boolean> work = new FutureTask<>(transfer::run);
            new Thread(work).start();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            if (run.getCurrentRepetition() % 2 == 0) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (transfer.percent() < 50 && System.nanoTime() < deadline) Thread.sleep(2);
                assertEquals(50, transfer.percent());
            }
            transfer.cancel();
            release.countDown();
            assertFalse(work.get(5, TimeUnit.SECONDS));
            assertTrue(transfer.cancelled());
            assertEquals("original", Files.readString(original));
            assertNoPart();
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test void updaterAndGameAgreeOnEveryLanguage() {
        for (var language : GdxGameText.languages()) {
            var text = new UpdateText(language.tag());
            assertEquals(language.tag(), text.language());
            var game = new GdxGameText(language.tag());
            assertEquals(game.translate("ui.option_pane.yes"), text.get("yes"));
            String glyphs = game.catalogCharacters();
            for (String key : java.util.List.of("updating", "updatingMod", "restarting", "invalid",
                    "installFailed", "downloadFailed")) {
                assertNotEquals(key, text.get(key));
                assertTrue(text.get(key).codePoints().allMatch(c -> glyphs.indexOf(c) >= 0),
                        () -> language.tag() + " lacks glyphs for " + text.get(key));
            }
        }
    }

    private HttpServer localServer() throws IOException {
        return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    private void assertNoPart() throws IOException {
        try (var files = Files.list(temp)) {
            assertFalse(files.anyMatch(p -> p.getFileName().toString().endsWith(".part")));
        }
    }

    private UpdaterService.ModRequest request(HttpServer server) {
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mod");
        return new UpdaterService.ModRequest(temp.resolve("mod"), "1.2", temp.resolve("game.jar"),
                uri, "", javaExecutable(), false);
    }

    private static Path javaExecutable() {
        return Path.of(System.getProperty("java.home"), "bin", java.io.File.separatorChar == '\\' ? "java.exe" : "java");
    }
}
