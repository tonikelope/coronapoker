package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.tonikelope.coronapoker.table.TableCommandSink;
import com.tonikelope.coronapoker.table.TableRenderer;
import com.tonikelope.coronapoker.table.TableSnapshot;
import com.tonikelope.coronapoker.table.TableVisualEvent;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/** Event adapter for the table scene hosted by the single GDX window. */
public final class GdxTableRenderer implements TableRenderer {

    static final int MAX_EVENTS_PER_FRAME = 8;
    private static final long EVENT_FRAME_BUDGET_NANOS = 2_000_000L;

    /**
     * A final visual barrier may release controller/network cleanup that waits
     * for owned executors.  It must never run inline on libGDX's render thread.
     * Table closure is rare, so a short-lived daemon avoids retaining another
     * application executor after the native window has closed.
     */
    private static final Executor TABLE_CLOSE_EXECUTOR = command -> {
        Thread worker = new Thread(command, "coronapoker-gdx-table-close");
        worker.setDaemon(true);
        worker.start();
    };

    private final TableCommandSink commands;
    private final GdxFrameTaskPump eventPump = new GdxFrameTaskPump(
            runnable -> Gdx.app.postRunnable(runnable), System::nanoTime,
            MAX_EVENTS_PER_FRAME, EVENT_FRAME_BUDGET_NANOS);
    private CompletableFuture<Void> opening;
    private volatile boolean closed;
    private volatile CoronaPokerGdxTable table;

    public GdxTableRenderer(TableCommandSink commands) {
        this.commands = Objects.requireNonNull(commands, "commands");
    }

    boolean isRendering(CoronaPokerGdxTable expected) {
        return expected != null && table == expected && !closed;
    }

    synchronized boolean openingWasCancelled() {
        return opening != null && opening.isCancelled();
    }

    @Override
    public CompletionStage<Void> open(TableSnapshot initialState) {
        Objects.requireNonNull(initialState, "initialState");
        CompletableFuture<Void> ready = new CompletableFuture<>();
        synchronized (this) {
            if (closed) throw new IllegalStateException("GDX table renderer is closed");
            if (opening != null) throw new IllegalStateException("GDX table renderer is already open");
            opening = ready;
        }
        try {
            GdxApplicationShell.requireActive().openTable(initialState, commands,
                    openedTable -> publishOpened(ready, openedTable), ready, () -> closed);
        } catch (Throwable error) {
            synchronized (this) {
                if (!closed) opening = null;
            }
            ready.completeExceptionally(error);
        }
        return ready;
    }

    private void publishOpened(CompletableFuture<Void> ready, CoronaPokerGdxTable openedTable) {
        synchronized (this) {
            if (closed || opening != ready) return;
            table = openedTable;
        }
        ready.complete(null);
    }

    @Override
    public CompletionStage<Void> render(TableVisualEvent event) {
        Objects.requireNonNull(event, "event");
        if (closed || table == null) {
            throw new IllegalStateException("GDX table renderer is not open");
        }
        CompletableFuture<Void> barrier = new CompletableFuture<>();
        CompletableFuture<Void> presentationBarrier;
        if (event instanceof TableVisualEvent.CloseTable) {
            presentationBarrier = new CompletableFuture<>();
            transferCompletionAsync(presentationBarrier, barrier,
                    TABLE_CLOSE_EXECUTOR);
        } else {
            presentationBarrier = barrier;
        }
        CompletableFuture<Void> queuedBarrier = presentationBarrier;
        eventPump.submit(() -> {
            try {
                CoronaPokerGdxTable current = table;
                if (current == null) {
                    throw new IllegalStateException(
                            "GDX table renderer closed before event delivery");
                }
                current.acceptEvent(event, queuedBarrier);
            } catch (Throwable error) {
                queuedBarrier.completeExceptionally(error);
            }
        }, queuedBarrier::completeExceptionally);
        return barrier;
    }

    static void transferCompletionAsync(CompletionStage<Void> source,
            CompletableFuture<Void> target, Executor executor) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(executor, "executor");
        source.whenCompleteAsync((ignored, failure) -> {
            if (failure == null) target.complete(null);
            else target.completeExceptionally(failure);
        }, executor);
    }

    @Override
    public CompletionStage<Void> collectCompletedHandCards() {
        CompletableFuture<Void> barrier = new CompletableFuture<>();
        eventPump.submit(() -> {
            CoronaPokerGdxTable current = table;
            if (current == null) barrier.complete(null);
            else current.collectCompletedHandCards(barrier);
        }, barrier::completeExceptionally);
        return barrier;
    }

    @Override
    public void close() {
        CompletableFuture<Void> ready;
        boolean cancelOpening;
        synchronized (this) {
            if (closed) return;
            closed = true;
            ready = opening;
            cancelOpening = table == null;
            table = null;
        }
        eventPump.close();
        if (ready == null) return;
        GdxApplicationShell shell = GdxApplicationShell.active();
        try {
            if (shell != null) shell.closeTable(ready);
        } finally {
            if (cancelOpening) ready.cancel(false);
        }
    }
}
