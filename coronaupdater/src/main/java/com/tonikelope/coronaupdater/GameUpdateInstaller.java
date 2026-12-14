package com.tonikelope.coronaupdater;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Installs a downloaded game JAR while keeping the previous installation recoverable. */
final class GameUpdateInstaller {

    private static final Logger LOG = Logger.getLogger(GameUpdateInstaller.class.getName());

    private GameUpdateInstaller() {
    }

    @FunctionalInterface
    interface Download {
        void to(Path stagingFile) throws IOException;
    }

    @FunctionalInterface
    interface Startup {
        boolean check(Path installedJar) throws IOException;
    }

    static void update(Path currentJar, Path targetJar, Download download,
            BooleanSupplier cancelled, Startup startup) throws IOException {
        Path current = currentJar.toAbsolutePath().normalize();
        Path target = targetJar.toAbsolutePath().normalize();
        Path directory = target.getParent();
        // Keep the lock file in place so every invocation locks the same file.
        try (FileChannel channel = FileChannel.open(directory.resolve(".coronapoker-update.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock lock = acquireLock(channel)) {
            Path staged = Files.createTempFile(directory, "coronapoker-update-", ".part");
            try {
                download.to(staged);
                if (!cancelled.getAsBoolean()) {
                    install(current, target, staged, startup);
                }
            } finally {
                deleteIfPossible(staged);
            }
        }
    }

    static FileLock acquireLock(FileChannel channel) throws IOException {
        try {
            FileLock lock = channel.tryLock();
            if (lock != null) return lock;
        } catch (OverlappingFileLockException alreadyUpdating) {
            throw new UpdateProblem("busy", "Another CoronaPoker update is in progress", null, alreadyUpdating);
        }
        throw new UpdateProblem("busy", "Another CoronaPoker update is in progress");
    }

    private static void install(Path current, Path target, Path staged, Startup startup)
            throws IOException {
        Path backup = null;
        boolean replacementStarted = false;
        try {
            if (!Files.notExists(target)) {
                backup = Files.createTempFile(target.getParent(), "CoronaPoker-previous-", ".jar");
                Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
            }
            replacementStarted = true;
            replace(staged, target);
            if (startup.check(target)) {
                deleteIfPossible(backup);
                if (!current.equals(target)) deleteIfPossible(current);
            }
            // Older JARs cannot confirm readiness, so keep the previous version.
        } catch (IOException | RuntimeException failure) {
            if (!replacementStarted) {
                deleteIfPossible(backup);
                throw failure;
            }
            try {
                if (backup == null) Files.deleteIfExists(target);
                else replace(backup, target);
            } catch (IOException | RuntimeException recoveryFailure) {
                Path previous = backup == null ? current : backup;
                IOException error = new UpdateProblem("backup", failure.getMessage()
                        + "\nCould not restore automatically. Previous JAR: " + previous, previous, failure);
                error.addSuppressed(recoveryFailure);
                throw error;
            }
            throw failure;
        }
    }

    private static void replace(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void deleteIfPossible(Path path) {
        if (path == null) return;
        try {
            Files.deleteIfExists(path);
        } catch (IOException | SecurityException failure) {
            LOG.log(Level.WARNING, "Could not remove " + path, failure);
        }
    }
}
