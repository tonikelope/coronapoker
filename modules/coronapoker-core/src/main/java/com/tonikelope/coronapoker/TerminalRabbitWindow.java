/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Orders the host's Rabbit window for one cryptographic hand. */
final class TerminalRabbitWindow {

    enum Phase { NORMAL, FINAL, PREPARE, OPEN, SEALED }

    private static final long CANCELLATION_POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(50L);

    private final byte[] handId;
    private final Set<String> ready = new HashSet<>();
    private Phase phase;

    TerminalRabbitWindow(byte[] handId) {
        if (handId == null || handId.length != CanonicalActionRecord.HAND_ID_BYTES) {
            throw new IllegalArgumentException("invalid Rabbit window hand ID");
        }
        this.handId = handId.clone();
    }

    boolean matches(byte[] handId) {
        return Arrays.equals(this.handId, handId);
    }

    synchronized void acceptPhase(Phase next) {
        Objects.requireNonNull(next, "phase");
        if (phase == next) {
            return;
        }
        boolean valid = switch (next) {
            case NORMAL, FINAL, PREPARE -> phase == null;
            case OPEN -> phase == Phase.PREPARE;
            case SEALED -> phase == Phase.OPEN;
        };
        if (!valid) {
            throw new IllegalStateException("invalid Rabbit window phase: " + phase + " -> " + next);
        }
        phase = next;
        notifyAll();
    }

    synchronized void acceptReady(String peer) {
        if (peer == null || peer.isBlank()) {
            throw new IllegalArgumentException("Rabbit window peer required");
        }
        if (ready.contains(peer)) {
            return;
        }
        if (phase != Phase.PREPARE) {
            throw new IllegalStateException("unexpected Rabbit window readiness in " + phase);
        }
        ready.add(peer);
        notifyAll();
    }

    synchronized Phase phase() {
        return phase;
    }

    synchronized boolean awaitReady(Set<String> peers, long timeoutMillis, BooleanSupplier canceled)
            throws InterruptedException {
        Set<String> expected = Set.copyOf(peers);
        boolean reached = await(timeoutMillis, canceled, () -> ready.containsAll(expected)
                || (phase != null && phase != Phase.PREPARE));
        return reached && ready.containsAll(expected);
    }

    synchronized Phase awaitPlan(long timeoutMillis, BooleanSupplier canceled)
            throws InterruptedException {
        if (!await(timeoutMillis, canceled, () -> phase != null)) {
            return null;
        }
        return phase == Phase.OPEN || phase == Phase.SEALED ? Phase.PREPARE : phase;
    }

    synchronized boolean awaitPhase(Phase expected, long timeoutMillis, BooleanSupplier canceled)
            throws InterruptedException {
        Objects.requireNonNull(expected, "expected phase");
        return await(timeoutMillis, canceled, () -> phase == expected
                || (expected == Phase.OPEN && phase == Phase.SEALED));
    }

    private boolean await(long timeoutMillis, BooleanSupplier canceled, BooleanSupplier condition)
            throws InterruptedException {
        Objects.requireNonNull(canceled, "cancellation supplier");
        if (timeoutMillis < 0L) {
            throw new IllegalArgumentException("negative Rabbit window timeout");
        }
        long start = System.nanoTime();
        long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (!canceled.getAsBoolean()) {
            if (condition.getAsBoolean()) {
                return true;
            }
            long remaining = timeoutNanos - (System.nanoTime() - start);
            if (remaining <= 0L) {
                return false;
            }
            TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, CANCELLATION_POLL_NANOS));
        }
        return false;
    }
}
