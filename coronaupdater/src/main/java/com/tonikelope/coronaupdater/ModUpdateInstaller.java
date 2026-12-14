package com.tonikelope.coronaupdater;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import net.lingala.zip4j.ZipFile;

/** Unpack beside the active MOD and switch only after the new tree is complete. */
final class ModUpdateInstaller {
    private ModUpdateInstaller() {}

    static void install(Path directory, Path archive, String password) throws IOException {
        Path current = directory.toAbsolutePath().normalize();
        Path parent = current.getParent();
        if (parent == null || !"mod".equalsIgnoreCase(current.getFileName().toString())
                || !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid MOD directory: " + current);
        }
        try (FileChannel channel = FileChannel.open(parent.resolve(".coronapoker-update.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock lock = GameUpdateInstaller.acquireLock(channel)) {
            Path staging = Files.createTempDirectory(parent, ".coronapoker-mod-");
            Path previous = staging.resolve("previous");
            try {
                Path unpacked = Files.createDirectory(staging.resolve("unpacked"));
                try (ZipFile zip = password.isEmpty() ? new ZipFile(archive.toFile())
                        : new ZipFile(archive.toFile(), password.toCharArray())) {
                    zip.extractAll(unpacked.toString());
                }
                boolean flat = manifest(unpacked);
                boolean nested = manifest(unpacked.resolve("mod"));
                if (flat == nested) throw new UpdateProblem("invalid", "Expected a single MOD with mod.xml");
                Path next = flat ? unpacked : unpacked.resolve("mod");
                Files.move(current, previous);
                try {
                    Files.move(next, current);
                } catch (IOException | RuntimeException failure) {
                    try {
                        Files.move(previous, current);
                    } catch (IOException | RuntimeException recovery) {
                        failure.addSuppressed(recovery);
                        throw new UpdateProblem("backup", "Could not restore automatically. Previous MOD: " + previous, previous, failure);
                    }
                    throw failure;
                }
                Helpers.deleteDirectory(previous.toString());
            } finally {
                // A failed rollback must never be followed by deletion of the only good copy.
                if (Files.notExists(previous, LinkOption.NOFOLLOW_LINKS)) {
                    Helpers.deleteDirectory(staging.toString());
                }
            }
        }
    }

    private static boolean manifest(Path root) {
        return Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(root.resolve("mod.xml"), LinkOption.NOFOLLOW_LINKS);
    }
}
