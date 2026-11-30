/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.tonikelope.coronapoker.core.game.GameLogSink;
import com.tonikelope.coronapoker.Crupier;
import com.tonikelope.coronapoker.table.TableSessionSummary;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Thread-safe bridge between the dealer log and the native GDX overlay. */
final class GdxGameLogSink implements GameLogSink {

    private static final int MAX_LINES = 4_000;
    private static final Logger LOGGER = Logger.getLogger(
            GdxGameLogSink.class.getName());
    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");
    private final ReentrantLock lock = new ReentrantLock();
    private final ArrayList<String> lines = new ArrayList<>();
    private final ArrayList<String> persistedLines = new ArrayList<>();
    private final Path logDirectory;
    private Path logFile;
    private boolean persistenceFailureReported;
    private List<ShowdownEntry> showdown = List.of();
    private Snapshot cachedSnapshot;
    private volatile Snapshot lastSnapshot = new Snapshot(List.of(), List.of());

    /** In-memory sink used by tests and renderer-only previews. */
    GdxGameLogSink() {
        this.logDirectory = null;
    }

    /** Production sink: one complete UTF-8 game log per opened table. */
    GdxGameLogSink(Path databaseLocation) {
        Objects.requireNonNull(databaseLocation, "databaseLocation");
        Path database = databaseLocation.toAbsolutePath().normalize();
        Path parent = database.getParent();
        this.logDirectory = (parent == null
                ? Path.of(System.getProperty("user.home"), ".coronapoker")
                : parent).resolve("logs").toAbsolutePath().normalize();
    }

    @Override
    public void print(String message) {
        lock.lock();
        try {
            String plain = GdxTableDialog.plainText(
                    Objects.requireNonNull(message, "message"));
            ArrayList<String> added = new ArrayList<>();
            for (String line : plain.split("\\R", -1)) {
                String tagged = GdxGameLogFormatter.tagSecurityLine(line);
                lines.add(tagged);
                persistedLines.add(tagged);
                added.add(tagged);
            }
            int overflow = lines.size() - MAX_LINES;
            if (overflow > 0) {
                lines.subList(0, overflow).clear();
            }
            cachedSnapshot = null;
            appendPersisted(added);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void updateShowdownCards(List<ShowdownEntry> entries) {
        lock.lock();
        try {
            showdown = List.copyOf(Objects.requireNonNull(entries, "entries"));
            for (int index = 0; index < lines.size(); index++) {
                lines.set(index, rewriteShowdownLine(lines.get(index), showdown));
            }
            for (int index = 0; index < persistedLines.size(); index++) {
                persistedLines.set(index, rewriteShowdownLine(
                        persistedLines.get(index), showdown));
            }
            cachedSnapshot = null;
            rewritePersisted();
        } finally {
            lock.unlock();
        }
    }

    /** Mirrors Swing by replacing the placeholder in its original log row. */
    static String rewriteShowdownLine(String line,
            List<ShowdownEntry> entries) {
        String result = line == null ? "" : line;
        if (entries == null || entries.isEmpty()) return result;
        for (ShowdownEntry entry : entries) {
            String nickname = entry.nickname();
            int searchFrom = 0;
            while (searchFrom < result.length()) {
                int nicknameAt = result.indexOf(nickname, searchFrom);
                if (nicknameAt < 0) break;
                int nicknameEnd = nicknameAt + nickname.length();
                boolean leftBoundary = nicknameAt == 0
                        || Character.isWhitespace(result.charAt(nicknameAt - 1))
                        || result.charAt(nicknameAt - 1) == ')';
                int placeholderAt = nicknameEnd;
                while (placeholderAt < result.length()
                        && result.charAt(placeholderAt) == ' ') {
                    placeholderAt++;
                }
                if (!leftBoundary || placeholderAt == nicknameEnd
                        || !result.startsWith("(---)", placeholderAt)) {
                    searchFrom = nicknameEnd;
                    continue;
                }
                int afterPlaceholder = placeholderAt + 5;
                if (!entry.revealed()) {
                    result = result.substring(0, placeholderAt) + "(***)"
                            + result.substring(afterPlaceholder);
                    break;
                }
                int detailAt = afterPlaceholder;
                while (detailAt < result.length()
                        && result.charAt(detailAt) == ' ') detailAt++;
                String detail = result.substring(detailAt);
                if (detail.isBlank() || detail.indexOf(' ') <= 0) break;
                result = result.substring(0, placeholderAt)
                        + "(" + entry.holeCards() + ") " + detail
                        + " -> " + entry.hand();
                break;
            }
        }
        return result;
    }

    Snapshot snapshot() {
        lock.lock();
        try {
            return snapshotLocked();
        } finally {
            lock.unlock();
        }
    }

    /** Complete text for export, including entries no longer shown in the overlay. */
    List<String> completeLines() {
        lock.lock();
        try {
            return List.copyOf(persistedLines);
        } finally {
            lock.unlock();
        }
    }

    /** The render thread keeps drawing the last complete snapshot while a write is in progress. */
    Snapshot presentationSnapshot() {
        if (!lock.tryLock()) return lastSnapshot;
        try {
            return snapshotLocked();
        } finally {
            lock.unlock();
        }
    }

    private Snapshot snapshotLocked() {
        if (cachedSnapshot == null) {
            cachedSnapshot = new Snapshot(lines, showdown);
            lastSnapshot = cachedSnapshot;
        }
        return cachedSnapshot;
    }

    void reset() {
        lock.lock();
        try {
            lines.clear();
            persistedLines.clear();
            showdown = List.of();
            cachedSnapshot = new Snapshot(lines, showdown);
            lastSnapshot = cachedSnapshot;
            beginPersistentSession();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void replaceHistory(List<String> messages) {
        lock.lock();
        try {
            lines.clear();
            persistedLines.clear();
            showdown = List.of();
            cachedSnapshot = null;
            truncatePersistentSession();
            Objects.requireNonNull(messages, "messages").forEach(this::print);
        } finally {
            lock.unlock();
        }
    }

    Path persistentLogPath() {
        return logFile;
    }

    private void beginPersistentSession() {
        if (logDirectory == null) return;
        try {
            Files.createDirectories(logDirectory);
            String base = "coronapoker_game_"
                    + FILE_TIME.format(LocalDateTime.now());
            Path candidate = logDirectory.resolve(base + ".log");
            int collision = 1;
            while (Files.exists(candidate)) {
                candidate = logDirectory.resolve(base + "_"
                        + collision++ + ".log");
            }
            Files.createFile(candidate);
            logFile = candidate.toAbsolutePath().normalize();
            persistenceFailureReported = false;
            LOGGER.log(Level.INFO, "GDX game log: {0}", logFile);
        } catch (Exception failure) {
            logFile = null;
            reportPersistenceFailure("create", failure);
        }
    }

    private void truncatePersistentSession() {
        if (logFile == null) return;
        try {
            Files.writeString(logFile, "", StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
        } catch (Exception failure) {
            reportPersistenceFailure("truncate", failure);
        }
    }

    private void appendPersisted(List<String> added) {
        if (logFile == null || added.isEmpty()) return;
        try {
            Files.write(logFile, added, StandardCharsets.UTF_8,
                    StandardOpenOption.APPEND);
        } catch (Exception failure) {
            reportPersistenceFailure("append", failure);
        }
    }

    private void rewritePersisted() {
        if (logFile == null) return;
        try {
            Files.write(logFile, persistedLines, StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
        } catch (Exception failure) {
            reportPersistenceFailure("rewrite", failure);
        }
    }

    private void reportPersistenceFailure(String operation,
            Exception failure) {
        if (persistenceFailureReported) return;
        persistenceFailureReported = true;
        LOGGER.log(Level.SEVERE, "Unable to " + operation
                + " the persistent GDX game log", failure);
    }

    void appendFinalSummary(TableSessionSummary summary,
            GdxGameText text) {
        lock.lock();
        try {
            Objects.requireNonNull(summary, "summary");
            Objects.requireNonNull(text, "text");
            if (!summary.hasBalances()
                    || summary.reason()
                    == TableSessionSummary.CloseReason.RECOVERABLE_STOP) {
                return;
            }
            print(text.translate("game.la_timba_ha_terminado_2") + " -> "
                    + finalSummaryDate(summary.endedAtMillis()) + " ("
                    + finalSummaryDuration(summary.durationSeconds()) + ")");
            print(finalResultTable(summary, text));
        } finally {
            lock.unlock();
        }
    }

    static String finalResultTable(TableSessionSummary summary,
            GdxGameText text) {
        String resultTitle = text.translate("ui.resultado");
        int nickWidth = "NICK".length();
        int resultWidth = resultTitle.length();
        ArrayList<String[]> rows = new ArrayList<>();
        for (TableSessionSummary.PlayerBalance balance : summary.balances()) {
            double result = balance.netResult();
            String resultText = result < 0d
                    ? text.translate("ui.pierde_2") + " "
                            + CoronaPokerGdxTable.formatAmount(-result)
                    : result > 0d
                            ? text.translate("ui.gana_4") + " "
                                    + CoronaPokerGdxTable.formatAmount(result)
                            : text.translate("ui.ni_gana_ni_pierde");
            nickWidth = Math.max(nickWidth, balance.nickname().length());
            resultWidth = Math.max(resultWidth, resultText.length());
            rows.add(new String[]{balance.nickname(), resultText});
        }
        int[] columns = {nickWidth, resultWidth};
        StringBuilder table = new StringBuilder("(##) ")
                .append(Crupier.gridBorderLine('\u250c', '\u252c', '\u2510', columns))
                .append("\n(##) ").append(Crupier.gridRowLine(
                        String.format("%-" + nickWidth + "s", "NICK"),
                        String.format("%-" + resultWidth + "s", resultTitle)))
                .append("\n(##) ")
                .append(Crupier.gridBorderLine('\u251c', '\u253c', '\u2524', columns));
        for (String[] row : rows) {
            table.append("\n(  ) ").append(Crupier.gridRowLine(
                    String.format("%-" + nickWidth + "s", row[0]),
                    String.format("%-" + resultWidth + "s", row[1])));
        }
        return table.append("\n(##) ")
                .append(Crupier.gridBorderLine('\u2514', '\u2534', '\u2518', columns))
                .toString();
    }

    private static String finalSummaryDate(long endedAtMillis) {
        return Instant.ofEpochMilli(endedAtMillis)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss"));
    }

    private static String finalSummaryDuration(long seconds) {
        long hours = seconds / 3_600L;
        long minutes = (seconds % 3_600L) / 60L;
        long remainder = seconds % 60L;
        return hours > 0L
                ? String.format("%d:%02d:%02d", hours, minutes, remainder)
                : String.format("%02d:%02d", minutes, remainder);
    }

    record Snapshot(List<String> lines, List<ShowdownEntry> showdown) {
        Snapshot {
            lines = List.copyOf(lines);
            showdown = List.copyOf(showdown);
        }
    }
}
