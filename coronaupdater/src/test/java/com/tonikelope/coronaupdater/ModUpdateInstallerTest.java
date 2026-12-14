package com.tonikelope.coronaupdater;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ModUpdateInstallerTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void bothSupportedLayoutsReplaceOnlyTheActiveMod() throws IOException {
        for (String root : new String[]{"mod/", ""}) {
            Path dir = temporary.newFolder().toPath();
            Path mod = Files.createDirectory(dir.resolve("mod"));
            Path backup = Files.createDirectory(dir.resolve("mod_bak"));
            Files.writeString(backup.resolve("mod.xml"), "unrelated");
            Files.writeString(mod.resolve("obsolete.txt"), "old");
            Path zip = archive(dir, root + "mod.xml", root + "decks/example.jpg");
            ModUpdateInstaller.install(mod, zip, "");
            assertEquals("new", Files.readString(mod.resolve("mod.xml")));
            assertTrue(Files.isRegularFile(mod.resolve("decks/example.jpg")));
            assertFalse(Files.exists(mod.resolve("obsolete.txt")));
            assertFalse(Files.exists(dir.resolve("mod.xml")));
            assertEquals("unrelated", Files.readString(backup.resolve("mod.xml")));
            assertClean(dir);
        }
    }

    @Test public void corruptIncompleteOrAmbiguousArchiveKeepsBothExistingTrees() throws IOException {
        Path dir = temporary.newFolder().toPath();
        Path mod = Files.createDirectory(dir.resolve("mod"));
        Path original = Files.writeString(mod.resolve("mod.xml"), "original");
        Path backup = Files.writeString(Files.createDirectory(dir.resolve("mod_bak")).resolve("mod.xml"), "backup");
        for (Path invalid : new Path[]{Files.writeString(dir.resolve("bad.zip"), "invalid"),
                archive(dir, "mod/image.jpg"), archive(dir, "mod.xml", "mod/mod.xml")}) {
            assertThrows(IOException.class, () -> ModUpdateInstaller.install(mod, invalid, ""));
            assertEquals("original", Files.readString(original));
            assertEquals("backup", Files.readString(backup));
            assertClean(dir);
        }
    }

    @Test public void modAndGameInstallersCannotOverlap() throws IOException {
        Path dir = temporary.newFolder().toPath();
        Path game = Files.writeString(dir.resolve("game.jar"), "original");
        Path mod = Files.createDirectory(dir.resolve("mod"));
        Path zip = archive(dir, "mod.xml");
        GameUpdateInstaller.update(game, game, staging ->
            assertThrows(IOException.class, () -> ModUpdateInstaller.install(mod, zip, "")),
                () -> true, installed -> false);
        assertFalse(Files.exists(mod.resolve("mod.xml")));
        assertClean(dir);
    }

    private static Path archive(Path parent, String... names) throws IOException {
        Path file = Files.createTempFile(parent, "test-", ".zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(new byte[]{'n','e','w'});
                zip.closeEntry();
            }
        }
        return file;
    }

    private static void assertClean(Path parent) throws IOException {
        try (var files = Files.list(parent)) {
            assertFalse(files.anyMatch(p -> p.getFileName().toString().startsWith(".coronapoker-mod-")));
        }
    }
}
