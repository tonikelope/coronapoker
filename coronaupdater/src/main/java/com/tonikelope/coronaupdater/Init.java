package com.tonikelope.coronaupdater;

import java.awt.BorderLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.FutureTask;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.*;

/** Standalone updater for older games and post-exit installer for integrated updates. */
public final class Init extends JFrame {
    private static final Logger LOG = Logger.getLogger(Init.class.getName());
    private final UpdateText text;
    private final UpdateCard card;
    private volatile boolean installing;
    private volatile boolean cancelled;
    private volatile HttpURLConnection connection;
    private String phase = "downloadFailed";

    Init(UpdateText text, ImageIcon mod) {
        super("CoronaPoker");
        this.text = text;
        setUndecorated(true);
        boolean soft = trySoftRoundedCorners();
        if (!soft) getContentPane().setBackground(UpdateCard.BACKGROUND);
        getContentPane().setLayout(new BorderLayout());
        card = new UpdateCard(text, mod);
        getContentPane().add(card);
        setIconImage(new ImageIcon(getClass().getResource("/images/avatar_default.png")).getImage());
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) { cancelDownload(); }
        });
        pack();
        if (!soft) applyWindowShape();
        setLocationRelativeTo(null);
    }

    private boolean trySoftRoundedCorners() {
        if (!getGraphicsConfiguration().getDevice().isWindowTranslucencySupported(
                java.awt.GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) return false;
        try {
            setBackground(new java.awt.Color(0, 0, 0, 0));
        } catch (UnsupportedOperationException | java.awt.IllegalComponentStateException unavailable) {
            return false;
        }
        setContentPane(new RoundedContentPane());
        return true;
    }

    private void applyWindowShape() {
        try {
            setShape(new java.awt.geom.RoundRectangle2D.Double(0, 0, getWidth(), getHeight(),
                    RoundedContentPane.ARC, RoundedContentPane.ARC));
        } catch (UnsupportedOperationException | java.awt.IllegalComponentStateException unavailable) {
            // The updater must also work on desktops without shaped windows.
        }
    }

    private synchronized boolean beginInstall() {
        if (cancelled) return false;
        installing = true;
        return true;
    }

    private void cancelDownload() {
        if (installing || !choose(text.get("confirmCancel"), "yes", "no")) return;
        synchronized (this) {
            if (installing) return;
            cancelled = true;
        }
        HttpURLConnection active = connection;
        if (active != null) Helpers.threadRun(active::disconnect);
    }

    private boolean choose(String message, String accept, String decline) {
        FutureTask<Boolean> decision = new FutureTask<>(() -> {
            Object[] choices = {text.get(accept), text.get(decline)};
            return JOptionPane.showOptionDialog(this, message, "CoronaPoker",
                    JOptionPane.YES_NO_OPTION, JOptionPane.PLAIN_MESSAGE, null, choices, choices[1]) == 0;
        });
        Helpers.GUIRunAndWait(decision);
        try {
            return decision.get();
        } catch (Exception failure) {
            LOG.log(Level.WARNING, "Could not present the update decision", failure);
            return false;
        }
    }

    private void showPhase(String message) {
        Helpers.GUIRun(() -> card.phase(message));
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("sun.java2d.uiScale", "1");
        if (args.length == 1 && "--apply".equals(args[0])) {
            PreparedInstall ready = PreparedInstall.receive();
            if (ready == null) return;
            try {
                run(ready.arguments(), new UpdateText(ready.language()), ready.file());
            } finally {
                GameUpdateInstaller.deleteIfPossible(ready.file());
            }
        } else {
            if (args.length < 3 || isMod(args) && args.length < 5) {
                System.exit(1);
                return;
            }
            boolean spanish = args.length >= (isMod(args) ? 6 : 4);
            run(args, UpdateText.previousClient(spanish, Path.of(System.getProperty("user.home"),
                    ".coronapoker", "coronapoker.properties")), null);
        }
    }

    private static boolean isMod(String[] args) {
        return args[0].replace('\\', '/').endsWith("/mod");
    }

    private static void run(String[] args, UpdateText text, Path staged) throws Exception {
        boolean mod = isMod(args);
        String updating = text.get(mod ? "updatingMod" : "updating") + " " + args[mod ? 1 : 0];
        boolean prepared = staged != null;
        FutureTask<Init> create = new FutureTask<>(() -> {
            Path icon = mod ? Path.of(args[0], "mod.png") : null;
            Init window = new Init(text, icon != null && Files.isReadable(icon) ? new ImageIcon(icon.toString()) : null);
            window.installing = prepared;
            window.showPhase(prepared ? text.get(mod ? "installMod" : "restarting") : updating);
            window.setVisible(true);
            return window;
        });
        SwingUtilities.invokeLater(create);
        Init window = create.get();
        boolean success = false;
        try {
            do {
                try {
                    window.phase = staged == null ? "downloadFailed" : "installFailed";
                    if (staged == null) window.showPhase(updating);
                    if (mod) window.updateMod(args, staged);
                    else window.updateGame(args, staged);
                    success = !window.cancelled;
                    break;
                } catch (Exception failure) {
                    if (window.cancelled) break;
                    LOG.log(Level.SEVERE, "Update failed", failure);
                    Helpers.GUIRun(() -> window.card.progress(0));
                    if (!window.choose(text.describe(failure, window.phase), "retry", "cancel")) break;
                    if (staged != null) GameUpdateInstaller.deleteIfPossible(staged);
                    staged = null;
                    window.installing = false;
                }
            } while (!window.cancelled);
        } finally {
            Helpers.GUIRunAndWait(window::dispose);
            if (staged != null) GameUpdateInstaller.deleteIfPossible(staged);
        }
        if (!success && !mod && !window.cancelled) {
            Helpers.openBrowserURLAndWait("https://github.com/tonikelope/coronapoker/releases/latest");
        }
        System.exit(success ? 0 : 1);
    }

    private void updateGame(String[] args, Path prepared) throws IOException {
        GameUpdateInstaller.update(Path.of(args[1]), Path.of(args[2]), staged -> {
            if (prepared == null) download(UpdateDownload.release(args[0]), staged);
            else Files.move(prepared, staged, StandardCopyOption.REPLACE_EXISTING);
            if (!cancelled) UpdateDownload.verifyGame(staged, args[0]);
            phase = "installFailed";
        }, () -> !beginInstall(), installed -> {
            phase = "startupFailed";
            showPhase(text.get("checking"));
            return GameStartup.check(installed);
        });
    }

    private void updateMod(String[] args, Path prepared) throws IOException {
        Path zip = prepared != null ? prepared : Files.createTempFile("coronapoker-mod-", ".zip");
        try {
            if (prepared == null) download(URI.create(args[3]), zip);
            if (!beginInstall()) return;
            phase = "installFailed";
            showPhase(text.get("installMod"));
            ModUpdateInstaller.install(Path.of(args[0]), zip, args[4]);
        } finally {
            GameUpdateInstaller.deleteIfPossible(zip);
        }
        phase = "startupFailed";
        CoronaPokerRelauncher.relaunch(args[2]);
    }

    private void download(URI uri, Path output) throws IOException {
        UpdateDownload.fetch(uri, output, () -> cancelled,
                percent -> Helpers.GUIRun(() -> card.progress(percent)), active -> connection = active);
    }
}
