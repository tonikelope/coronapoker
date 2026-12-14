package com.tonikelope.coronaupdater;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** The game retains ownership of the staged file until it explicitly commits the handoff. */
record PreparedInstall(String language, Path file, String[] arguments) {
    static PreparedInstall receive() throws Exception {
        ProcessHandle parent = ProcessHandle.current().parent().orElseThrow();
        DataInputStream in = new DataInputStream(System.in);
        if (in.readLong() != parent.pid()) throw new IOException("Unexpected updater parent");
        String language = in.readUTF();
        Path staged = Path.of(in.readUTF()).toAbsolutePath().normalize();
        boolean mod = in.readBoolean();
        String[] args = new String[mod ? 5 : 3];
        for (int i = 0; i < args.length; i++) args[i] = in.readUTF();
        Path destination = Path.of(args[mod ? 0 : 2]).toAbsolutePath().normalize();
        if (!staged.getParent().equals(destination.getParent())
                || !staged.getFileName().toString().matches("coronapoker-update-[0-9]+[.]part")
                || !Files.isRegularFile(staged, LinkOption.NOFOLLOW_LINKS)
                || mod != args[0].replace('\\', '/').endsWith("/mod")) {
            throw new IOException("Unexpected staged update");
        }
        // Confirm that this JVM can read the entire request before the game exits.
        System.out.println("CORONAPOKER-READY-1");
        System.out.flush();
        if (in.read() != 1) return null;
        try {
            parent.onExit().get(90, TimeUnit.SECONDS);
            return new PreparedInstall(language, staged, args);
        } catch (Exception failure) {
            GameUpdateInstaller.deleteIfPossible(staged);
            throw failure;
        }
    }
}
