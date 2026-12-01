/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.tonikelope.coronapoker.DebugLog;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/** Owns the selected archive while the shared debug log continues recording. */
final class GdxDebugHistory {

    static final int CURRENT = 0;
    enum Update { NONE, ARCHIVE_LOADED, READ_FAILED }

    private static final Executor READER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "CoronaPoker-debug-history");
        thread.setDaemon(true);
        return thread;
    });

    private final Supplier<List<GdxDebugFile.Archive>> catalogSource;
    private final Executor reader;
    private boolean catalogRequested;
    private List<GdxDebugFile.Archive> archives = List.of();
    private List<String> labels = List.of();
    private CompletableFuture<List<GdxDebugFile.Archive>> catalogRead;
    private CompletableFuture<LoadedArchive> archiveRead;
    private LoadedArchive displayedArchive;

    GdxDebugHistory() {
        this(() -> {
            try {
                return GdxDebugFile.archives();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }, READER);
    }

    GdxDebugHistory(Supplier<List<GdxDebugFile.Archive>> catalogSource, Executor reader) {
        this.catalogSource = catalogSource;
        this.reader = reader;
    }

    void reset() {
        if (catalogRead != null) catalogRead.cancel(false);
        catalogRead = null;
        catalogRequested = false;
        archives = List.of();
        labels = List.of();
        select(CURRENT);
    }

    List<String> labels(GdxGameText text) {
        String current = text.translate("gdx.settings.debug.history.current");
        if (labels.isEmpty() || !labels.get(CURRENT).equals(current)) {
            var names = new ArrayList<String>(archives.size() + 1);
            names.add(current);
            for (var archive : archives) names.add(archive.label());
            labels = List.copyOf(names);
        }
        return labels;
    }

    int selection() {
        return displayedArchive == null ? CURRENT : displayedArchive.index();
    }

    void select(int option) {
        if (option < CURRENT || option > archives.size()) return;
        if (archiveRead != null) archiveRead.cancel(false);
        archiveRead = null;
        if (option == CURRENT) {
            displayedArchive = null;
            return;
        }
        GdxDebugFile.Archive archive = archives.get(option - 1);
        archiveRead = CompletableFuture.supplyAsync(() -> {
            try {
                String text = archive.read();
                return new LoadedArchive(option, text, text.lines().toList());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }, reader);
    }

    Update update() {
        if (!catalogRequested) {
            catalogRequested = true;
            catalogRead = CompletableFuture.supplyAsync(catalogSource, reader);
        }
        if (catalogRead != null && catalogRead.isDone()) {
            try {
                archives = catalogRead.join();
                labels = List.of();
            } catch (CompletionException failure) {
                return Update.READ_FAILED;
            } finally {
                catalogRead = null;
            }
        }
        if (archiveRead != null && archiveRead.isDone()) {
            try {
                displayedArchive = archiveRead.join();
                return Update.ARCHIVE_LOADED;
            } catch (CompletionException failure) {
                return Update.READ_FAILED;
            } finally {
                archiveRead = null;
            }
        }
        return Update.NONE;
    }

    String displayedText() {
        return displayedArchive == null ? DebugLog.snapshot() : displayedArchive.text();
    }

    List<String> displayedLines() {
        return displayedArchive == null ? displayedText().lines().toList()
                : displayedArchive.lines();
    }

    GdxDebugShareDialog.Content shareContent() {
        return new GdxDebugShareDialog.Content(displayedText(), GdxDebugShareServer.LogKind.DEBUG);
    }

    private record LoadedArchive(int index, String text, List<String> lines) { }
}
