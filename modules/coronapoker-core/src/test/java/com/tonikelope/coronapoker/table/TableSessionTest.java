package com.tonikelope.coronapoker.table;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TableSessionTest {

    @Test
    void engineStartsOnlyAfterRendererOpeningBarrier() {
        CompletableFuture<Void> rendererReady = new CompletableFuture<>();
        AtomicInteger starts = new AtomicInteger();
        List<String> order = new ArrayList<>();
        TableEventBridge bridge = new TableEventBridge();
        TableSession session = new TableSession(emptyTable(), command -> { }, bridge,
                () -> {
                    order.add("engine");
                    starts.incrementAndGet();
                    return CompletableFuture.completedFuture(null);
                });

        CompletionStage<Void> attached = session.attach(new TableRenderer() {
            @Override public CompletionStage<Void> open(TableSnapshot initialState) {
                order.add("renderer");
                return rendererReady;
            }
            @Override public CompletionStage<Void> render(TableVisualEvent event) {
                return CompletableFuture.completedFuture(null);
            }
            @Override public void close() { order.add("closed"); }
        });

        assertEquals(List.of("renderer"), order);
        assertEquals(0, starts.get());
        rendererReady.complete(null);
        attached.toCompletableFuture().join();
        assertEquals(List.of("renderer", "engine"), order);
        assertEquals(1, starts.get());
        assertThrows(java.util.concurrent.CompletionException.class, () ->
                session.attach(new NoOpRenderer()).toCompletableFuture().join());
    }

    @Test
    void rendererCloseIsPublishedOnlyAfterOwnedResourcesStop() {
        List<String> order = new ArrayList<>();
        TableEventBridge bridge = new TableEventBridge();
        TableSession session = new TableSession(emptyTable(), command -> { },
                bridge, () -> CompletableFuture.completedFuture(null),
                () -> order.add("resource"));
        session.attach(new TableRenderer() {
            @Override public CompletionStage<Void> open(TableSnapshot initialState) {
                return CompletableFuture.completedFuture(null);
            }
            @Override public CompletionStage<Void> render(TableVisualEvent event) {
                return CompletableFuture.completedFuture(null);
            }
            @Override public void close() { order.add("renderer"); }
        }).toCompletableFuture().join();

        session.close();

        assertEquals(List.of("resource", "renderer"), order);
    }


    @Test
    void rendererOpeningFailureClosesWhileAuthoritativePublicationIsInFlight()
            throws Exception {
        TableEventBridge bridge = new TableEventBridge();
        CompletableFuture<Void> rendererReady = new CompletableFuture<>();
        AtomicBoolean resourceClosed = new AtomicBoolean();
        TableSession session = new TableSession(emptyTable(), command -> { },
                bridge, () -> {
                    throw new AssertionError("Dealer must not start after a failed opening");
                }, () -> resourceClosed.set(true));
        CompletableFuture<Void> opening = session.attach(new TableRenderer() {
            @Override
            public CompletionStage<Void> open(TableSnapshot initialState) {
                return rendererReady;
            }

            @Override
            public CompletionStage<Void> render(TableVisualEvent event) {
                throw new AssertionError("A failed opening must not render events");
            }

            @Override
            public void close() { }
        }).toCompletableFuture();

        CountDownLatch failingOpening = new CountDownLatch(1);
        CountDownLatch releaseOpening = new CountDownLatch(1);
        bridge.publish(TableSessionTest::preparationEvent)
                .whenComplete((ignored, failure) -> {
                    failingOpening.countDown();
                    try {
                        releaseOpening.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                });
        Thread failureThread = new Thread(() -> rendererReady.completeExceptionally(
                new IllegalStateException("opening failed")), "table-opening-failure");
        failureThread.setDaemon(true);
        failureThread.start();

        AtomicBoolean publicationSequenced = new AtomicBoolean();
        FutureTask<CompletionStage<Void>> publication = new FutureTask<>(
                () -> bridge.publishAuthoritative(sequence -> {
                    publicationSequenced.set(true);
                    return preparationEvent(sequence);
                }));
        Thread publisher = new Thread(publication, "table-authoritative-publisher");
        publisher.setDaemon(true);
        try {
            assertTrue(failingOpening.await(3, TimeUnit.SECONDS));
            publisher.start();
            waitForPublicationAttempt(publisher, publication);
        } finally {
            releaseOpening.countDown();
        }

        assertThrows(ExecutionException.class, () -> opening.get(3, TimeUnit.SECONDS));
        CompletionStage<Void> published = publication.get(3, TimeUnit.SECONDS);
        assertThrows(ExecutionException.class, () ->
                published.toCompletableFuture().get(3, TimeUnit.SECONDS));
        assertTrue(resourceClosed.get());
        assertFalse(publicationSequenced.get(),
                "a publication abandoned during opening must not reach the observer");
    }

    private static void waitForPublicationAttempt(Thread publisher,
            FutureTask<?> publication) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            if (publication.isDone()) return;
            if (publisher.getState() == Thread.State.BLOCKED) {
                for (StackTraceElement frame : publisher.getStackTrace()) {
                    if (TablePresentation.class.getName().equals(frame.getClassName())
                            && "publish".equals(frame.getMethodName())) {
                        return;
                    }
                }
            }
            Thread.sleep(5L);
        }
        throw new AssertionError("Publisher did not reach the presentation monitor");
    }

    private static TableVisualEvent preparationEvent(long sequence) {
        return new TableVisualEvent.PreparationStatus(sequence,
                TableVisualEvent.PreparationStatus.Phase.DRAWING_SEATS);
    }

    private static TableSnapshot emptyTable() {
        return new TableSnapshot(0, "ana", TableSnapshot.Street.WAITING,
                0, "", false, List.of(), List.of());
    }

    private static final class NoOpRenderer implements TableRenderer {
        @Override public CompletionStage<Void> open(TableSnapshot initialState) {
            return CompletableFuture.completedFuture(null);
        }
        @Override public CompletionStage<Void> render(TableVisualEvent event) {
            return CompletableFuture.completedFuture(null);
        }
        @Override public void close() { }
    }
}
