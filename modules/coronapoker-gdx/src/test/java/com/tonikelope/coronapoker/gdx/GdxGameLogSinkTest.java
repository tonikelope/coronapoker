/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tonikelope.coronapoker.core.game.GameLogSink.ShowdownEntry;
import com.tonikelope.coronapoker.table.TableSessionSummary;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class GdxGameLogSinkTest {

    @TempDir
    Path temporary;

    @Test
    void reusesTheSnapshotUntilTheLogChanges() {
        GdxGameLogSink sink = new GdxGameLogSink();
        sink.print("Ana (---) PAREJA DE ASES");
        var original = sink.snapshot();
        assertSame(original, sink.snapshot());
        sink.updateShowdownCards(List.of(new ShowdownEntry("Ana", false, "", "")));
        assertEquals(List.of("Ana (***) PAREJA DE ASES"), sink.snapshot().lines());
        assertEquals(List.of("Ana (---) PAREJA DE ASES"), original.lines());
        sink.replaceHistory(List.of("Historial recuperado"));
        assertEquals(List.of("Historial recuperado"), sink.snapshot().lines());
        sink.reset();
        assertTrue(sink.snapshot().lines().isEmpty());
    }

    @Test
    void completeLogKeepsEntriesThatAreOlderThanTheOverlayHistory() {
        GdxGameLogSink sink = new GdxGameLogSink();
        sink.print("First hand");
        for (int i = 0; i < 4_000; i++) sink.print("Hand " + i);
        assertFalse(sink.snapshot().lines().contains("First hand"));
        List<String> exported = sink.completeLines();
        sink.print("Later entry");
        assertEquals(4_001, exported.size());
        assertEquals("First hand", exported.get(0));
        assertEquals("Hand 3999", exported.get(4_000));
    }

    @Test
    void presentationUsesTheLastSnapshotDuringAConcurrentWrite() throws Exception {
        GdxGameLogSink sink = new GdxGameLogSink();
        sink.print("first");
        var previous = sink.presentationSnapshot();
        Field lockField = GdxGameLogSink.class.getDeclaredField("lock");
        lockField.setAccessible(true);
        var writeLock = (ReentrantLock) lockField.get(sink);
        var writing = new CountDownLatch(1);
        var finishWrite = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var write = workers.submit(() -> {
                writeLock.lock();
                try {
                    sink.print("second");
                    writing.countDown();
                    finishWrite.await();
                    return null;
                } finally {
                    writeLock.unlock();
                }
            });
            assertTrue(writing.await(2, TimeUnit.SECONDS));
            var render = workers.submit(sink::presentationSnapshot);
            assertSame(previous, render.get(2, TimeUnit.SECONDS));
            finishWrite.countDown();
            write.get(2, TimeUnit.SECONDS);
            assertEquals(List.of("first", "second"), sink.presentationSnapshot().lines());
        } finally {
            finishWrite.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void showdownRewritesOriginalRowsExactlyOnceLikeSwing() {
        GdxGameLogSink sink = new GdxGameLogSink();
        sink.print("(  )CoronaBot$1   (---)   PAREJA DE ASES");
        sink.print("(  )CoronaBot$2   (---)   CARTA ALTA");

        sink.updateShowdownCards(List.of(
                new ShowdownEntry("CoronaBot$1", true,
                        "A♥ A♣", "TRÍO DE ASES"),
                new ShowdownEntry("CoronaBot$2", false, "", "")));

        assertEquals(List.of(
                "(  )CoronaBot$1   (A♥ A♣) PAREJA DE ASES -> TRÍO DE ASES",
                "(  )CoronaBot$2   (***)   CARTA ALTA"),
                sink.snapshot().lines());
    }

    @Test
    void nicknameReplacementIsLiteralAndDoesNotTouchOtherPlayers() {
        String line = "(  )XCoronaBot$1 (---) PAREJA";
        assertEquals(line, GdxGameLogSink.rewriteShowdownLine(line,
                List.of(new ShowdownEntry("CoronaBot$1", false, "", ""))));
    }

    @Test
    void completedSessionAppendsTheFinalBalanceTableLikeSwing() {
        GdxGameLogSink sink = new GdxGameLogSink();
        TableSessionSummary summary = new TableSessionSummary("local", 4,
                125L, 0L, TableSessionSummary.CloseReason.COMPLETED,
                List.of(
                        new TableSessionSummary.PlayerBalance(
                                "local", 12.5d, 10d, 0),
                        new TableSessionSummary.PlayerBalance(
                                "rival", 7.5d, 10d, 0),
                        new TableSessionSummary.PlayerBalance(
                                "even", 10d, 10d, 0)));

        sink.appendFinalSummary(summary, new GdxGameText("es"));

        String log = String.join("\n", sink.snapshot().lines());
        assertTrue(log.contains("LA TIMBA HA TERMINADO"));
        assertTrue(log.contains("NICK"));
        assertTrue(log.contains("RESULTADO"));
        assertTrue(log.contains("local"));
        assertTrue(log.contains("GANA 2.50"));
        assertTrue(log.contains("PIERDE 2.50"));
        assertTrue(log.contains("NI GANA NI PIERDE"));
    }

    @Test
    void recoverableStopDoesNotForgeACompletedSessionLog() {
        GdxGameLogSink sink = new GdxGameLogSink();
        TableSessionSummary summary = new TableSessionSummary("local", 4,
                125L, 0L,
                TableSessionSummary.CloseReason.RECOVERABLE_STOP,
                List.of(new TableSessionSummary.PlayerBalance(
                        "local", 12.5d, 10d, 0)));

        sink.appendFinalSummary(summary, new GdxGameText("es"));

        assertFalse(sink.snapshot().lines().stream()
                .anyMatch(line -> line.contains("LA TIMBA HA TERMINADO")));
    }

    @Test
    void productionSinkPersistsCompleteSessionAndShowdownRewrite()
            throws Exception {
        GdxGameLogSink sink = new GdxGameLogSink(
                temporary.resolve("profile.db"));
        sink.reset();
        sink.print("first");
        sink.print("Bot$1   (---)   PAIR OF ACES");
        sink.updateShowdownCards(List.of(new ShowdownEntry(
                "Bot$1", true, "A♥ A♣", "THREE OF A KIND")));

        Path file = sink.persistentLogPath();
        assertTrue(file.startsWith(temporary.resolve("logs")));
        assertTrue(Files.isRegularFile(file));
        assertEquals(List.of("first",
                "Bot$1   (A♥ A♣) PAIR OF ACES -> THREE OF A KIND"),
                Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    @Test
    void authenticatedHistoryReplacementKeepsTheSameSessionFile()
            throws Exception {
        GdxGameLogSink sink = new GdxGameLogSink(
                temporary.resolve("profile.db"));
        sink.reset();
        Path file = sink.persistentLogPath();
        sink.print("stale");

        sink.replaceHistory(List.of("authoritative 1", "authoritative 2"));

        assertEquals(file, sink.persistentLogPath());
        assertEquals(List.of("authoritative 1", "authoritative 2"),
                Files.readAllLines(file, StandardCharsets.UTF_8));
    }
}
