package com.tonikelope.coronaupdater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class GameUpdateInstallerTest {

    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void confirmedStartupRemovesThePreviousJar() throws Exception {
        Path directory = temporary.newFolder().toPath();
        Path target = Files.writeString(directory.resolve("CoronaPoker.jar"), "previous");
        Path logs = directory.resolve("logs");

        GameUpdateInstaller.update(target, target, stage -> writeGame(stage, ReadyGame.class, true),
                () -> false, installed -> {
                    assertEquals("previous", Files.readString(backups(directory).get(0)));
                    return GameStartup.check(installed, logs);
                });

        assertTrue(backups(directory).isEmpty());
        assertTrue(readLog(logs).contains("Main menu confirmed"));
    }

    @Test
    public void earlyLaunchFailureRestoresTheInstalledJarAndRecordsTheError() throws Exception {
        Path directory = temporary.newFolder().toPath();
        Path installed = Files.writeString(directory.resolve("CoronaPoker.jar"), "previous");
        Path logs = directory.resolve("logs");

        IOException error = assertThrows(IOException.class, () -> GameUpdateInstaller.update(
                installed, installed, stage -> writeGame(stage, FailedGame.class, true),
                () -> false, candidate -> GameStartup.check(candidate, logs)));

        assertTrue(error.getMessage().contains("exit code 7"));
        assertEquals("previous", Files.readString(installed));
        assertTrue(backups(directory).isEmpty());
        assertTrue(readLog(logs).contains("fixture JVM launch failed"));
    }

    @Test
    public void legacyStartupKeepsRecoveryJarWithoutClaimingConfirmation() throws Exception {
        Path directory = temporary.newFolder().toPath();
        Path installed = Files.writeString(directory.resolve("CoronaPoker.jar"), "previous");
        Path logs = directory.resolve("logs");

        GameUpdateInstaller.update(installed, installed, stage -> writeGame(stage, LegacyGame.class, false),
                () -> false, candidate -> GameStartup.check(candidate, logs));

        assertEquals("previous", Files.readString(backups(directory).get(0)));
        assertTrue(readLog(logs).contains("Legacy startup unconfirmed"));
    }

    @Test
    public void runningWithoutConfirmationTimesOutAndRestoresTheInstalledJar() throws Exception {
        Path directory = temporary.newFolder().toPath();
        Path installed = Files.writeString(directory.resolve("CoronaPoker.jar"), "previous");
        IOException error = assertThrows(IOException.class, () -> GameUpdateInstaller.update(
                installed, installed, stage -> writeGame(stage, HungGame.class, true), () -> false,
                candidate -> {
                    Process process = CoronaPokerRelauncher.applicationProcess(candidate, false).start();
                    try {
                        return GameStartup.await(process, directory.resolve("ready"), Duration.ofMillis(120));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException(interrupted);
                    } finally {
                        process.destroyForcibly();
                        try {
                            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IOException(interrupted);
                        }
                    }
                }));

        assertTrue(error.getMessage().contains("did not confirm startup"));
        assertEquals("previous", Files.readString(installed));
    }

    @Test
    public void failedPortableUpdateKeepsOldJarAndRestoresAnExistingDestination() throws Exception {
        Path directory = temporary.newFolder().toPath();
        Path previous = Files.writeString(directory.resolve("CoronaPoker_old.jar"), "previous");
        Path target = Files.writeString(directory.resolve("CoronaPoker_new.jar"), "existing destination");

        assertThrows(IOException.class, () -> GameUpdateInstaller.update(previous, target,
                stage -> Files.writeString(stage, "new download"), () -> false,
                candidate -> { throw new IOException("startup failed"); }));

        assertEquals("previous", Files.readString(previous));
        assertEquals("existing destination", Files.readString(target));
        assertTrue(backups(directory).isEmpty());
    }

    @Test
    public void cancelledAndConcurrentUpdatesLeaveTheInstalledJarUnchanged() throws Exception {
        Path directory = temporary.newFolder().toPath();
        Path installed = Files.writeString(directory.resolve("CoronaPoker.jar"), "previous");

        GameUpdateInstaller.update(installed, installed, stage -> {
            Files.writeString(stage, "incomplete");
            IOException error = assertThrows(IOException.class, () -> GameUpdateInstaller.update(installed,
                    installed, other -> fail("A concurrent download must not start"), () -> false,
                    candidate -> { throw new AssertionError("Unexpected concurrent startup"); }));
            assertTrue(error.getMessage().contains("Another CoronaPoker update"));
        }, () -> true, candidate -> { throw new AssertionError("Unexpected startup after cancellation"); });

        assertEquals("previous", Files.readString(installed));
        try (var files = Files.list(directory)) {
            assertFalse(files.anyMatch(path -> path.getFileName().toString().endsWith(".part")));
        }
    }

    private static List<Path> backups(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().startsWith("CoronaPoker-previous-")).toList();
        }
    }

    private static String readLog(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            return Files.readString(files.findFirst().orElseThrow());
        }
    }

    private static void writeGame(Path file, Class<?> main, boolean supportsConfirmation) throws IOException {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.put(Attributes.Name.MAIN_CLASS, main.getName());
        if (supportsConfirmation) attributes.putValue(GameStartup.READY_ATTRIBUTE, "1");
        String classFile = main.getName().replace('.', '/') + ".class";
        try (var archive = new JarOutputStream(Files.newOutputStream(file), manifest);
                var input = main.getResourceAsStream("/" + classFile)) {
            archive.putNextEntry(new JarEntry(classFile));
            input.transferTo(archive);
            archive.closeEntry();
        }
    }

    public static final class ReadyGame {
        public static void main(String[] args) throws IOException {
            Files.createFile(Path.of(System.getenv("CORONAPOKER_UPDATE_READY_FILE_V1")));
        }
    }

    public static final class FailedGame {
        public static void main(String[] args) {
            System.err.println("fixture JVM launch failed");
            System.exit(7);
        }
    }

    public static final class LegacyGame {
        public static void main(String[] args) {
        }
    }

    public static final class HungGame {
        public static void main(String[] args) throws InterruptedException {
            Thread.sleep(30_000);
        }
    }
}
