/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker;

import com.tonikelope.coronapoker.core.game.GamePeerController;
import com.tonikelope.coronapoker.crypto.DealChain;
import com.tonikelope.coronapoker.crypto.RistrettoSRA;
import com.tonikelope.coronapoker.crypto.UnlockChainWire;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static com.tonikelope.coronapoker.Crupier.UnlockWaitAction.*;
import static com.tonikelope.coronapoker.Crupier.UnlockWaitEnd.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteUnlockWaitTest {
    private static final String HELPER = "helper";
    private static final int TURN = Crupier.UNLOCK_PHASE_TURN;
    private static final int RIVER = Crupier.UNLOCK_PHASE_RIVER;

    @Test
    void collectorKeepsScanningAfterAResponseForAnotherRequestSlot() {
        var fixture = new Fixture();
        String oldContribution = fixture.contribution(TURN);
        String currentContribution = fixture.contribution(RIVER);
        var peer = fixture.peer(() -> {
            var mailbox = fixture.dealer.getReceived_commands();
            mailbox.add("GAME#701#READY");
            mailbox.add(fixture.response(702, 1, oldContribution));
            mailbox.add("GAME#703#READY");
            mailbox.add(fixture.response(704, currentContribution));
        });

        var reply = fixture.dealer.requestRemoteUnlockChain(HELPER, peer, RIVER, fixture.request(RIVER));
        assertEquals(MATCHED, reply.end());
        assertEquals(currentContribution, reply.items().get(0).chains.get(0));
        assertEquals("GAME#701#READY", fixture.dealer.getReceived_commands().poll());
        assertEquals("GAME#703#READY", fixture.dealer.getReceived_commands().poll());
        assertTrue(fixture.dealer.getReceived_commands().isEmpty());
    }

    @Test
    void collectorStopsBeforeReadingRepliesWhenHandIsReplacedOnSend() {
        var fixture = new Fixture();
        String contribution = fixture.contribution(TURN);
        var peer = fixture.peer(() -> {
            fixture.dealer.getReceived_commands().add(fixture.response(705, contribution));
            fixture.dealer.current_hand_id = fixture.dealer.current_hand_id.clone();
        });

        var reply = fixture.dealer.requestRemoteUnlockChain(HELPER, peer, TURN, fixture.request(TURN));
        assertEquals(CLOSED, reply.end());
        assertNull(reply.items());
    }

    @Test
    void dealerRechecksCloseAfterTheCollectorAcceptsTheResponse() throws Exception {
        var fixture = new Fixture();
        String contribution = fixture.contribution(TURN);
        var reply = fixture.dealer.requestRemoteUnlockChain(HELPER, fixture.peer(() ->
                fixture.dealer.getReceived_commands().add(fixture.response(706, contribution))),
                TURN, fixture.request(TURN));
        assertEquals(MATCHED, reply.end());

        fixture.dealer.setFin_de_la_transmision(true);
        assertTrue(stopBeforeDelivery(fixture.dealer, reply, TURN));
        assertFalse(fixture.dealer.isForce_recover());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pendingLossAfterAValidRabbitResponseLeavesTheSignalForTheDealer() throws Exception {
        var fixture = new Fixture();
        int rabbit = Crupier.UNLOCK_PHASE_RABBIT_TURN;
        String contribution = fixture.contribution(rabbit);
        var reply = fixture.dealer.requestRemoteUnlockChain(HELPER, fixture.peer(() ->
                fixture.dealer.getReceived_commands().add(fixture.response(707, contribution))),
                rabbit, fixture.request(rabbit));
        assertEquals(MATCHED, reply.end());

        var field = Crupier.class.getDeclaredField("pending_dealer_abort_reason");
        field.setAccessible(true);
        var pending = (AtomicReference<String>) field.get(fixture.dealer);
        pending.set("peer.community_unlock_no_testament");
        assertTrue(stopBeforeDelivery(fixture.dealer, reply, rabbit));
        assertEquals("peer.community_unlock_no_testament", pending.get());
        assertFalse(fixture.dealer.isForce_recover());
    }

    private static boolean stopBeforeDelivery(Crupier dealer, Crupier.UnlockReply reply, int phase)
            throws ReflectiveOperationException {
        var stop = Crupier.class.getDeclaredMethod("stopAfterUnlockWait", Crupier.UnlockWaitEnd.class, int.class);
        stop.setAccessible(true);
        return (boolean) stop.invoke(dealer, reply.end(), phase);
    }

    @Test
    void isolatedPreflopInterruptionPropagatesToTheDealerLoop() {
        var fixture = new Fixture();
        Thread.currentThread().interrupt();
        try {
            var failure = assertThrows(InvocationTargetException.class, () -> stopBeforeDelivery(
                    fixture.dealer, new Crupier.UnlockReply(INTERRUPTED, null), Crupier.UNLOCK_PHASE_POCKET));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertTrue(Thread.currentThread().isInterrupted());
            assertFalse(fixture.dealer.isFin_de_la_transmision());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void interruptedWaitReturnsItsCauseAndPreservesTheInterrupt() throws Exception {
        var fixture = new Fixture();
        var send = new CountDownLatch(1);
        var waiter = new AtomicReference<Thread>();
        var executor = Executors.newSingleThreadExecutor();
        try {
            var result = executor.submit(() -> {
                waiter.set(Thread.currentThread());
                var reply = fixture.dealer.requestRemoteUnlockChain(
                        HELPER, fixture.peer(send::countDown), TURN, fixture.request(TURN));
                assertTrue(Thread.currentThread().isInterrupted());
                return reply;
            });
            assertTrue(send.await(3, TimeUnit.SECONDS));
            Thread waitingThread = waiter.get();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (Arrays.stream(waitingThread.getStackTrace()).noneMatch(frame ->
                    frame.getClassName().equals(GameCommandMailbox.class.getName())
                            && frame.getMethodName().equals("awaitAfterScan"))) {
                assertTrue(System.nanoTime() - deadline < 0, "The collector did not enter the mailbox wait");
                Thread.sleep(2);
            }
            waitingThread.interrupt();
            var reply = result.get(3, TimeUnit.SECONDS);
            assertEquals(INTERRUPTED, reply.end());
            assertNull(reply.items());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void secondBoardAndOptionalRabbitHaveDistinctCancellationDecisions() {
        int sideB = Crupier.UNLOCK_PHASE_RIT2_TURN;
        int rabbit = Crupier.UNLOCK_PHASE_RABBIT_RIVER;
        int deferred = Crupier.UNLOCK_PHASE_POCKET_STRADDLE;
        assertEquals(CONTINUE, Crupier.unlockWaitAction(NO_REPLY, deferred));
        assertEquals(REFUND, Crupier.unlockWaitAction(PENDING_MISDEAL, Crupier.UNLOCK_PHASE_POCKET));
        assertEquals(REFUND, Crupier.unlockWaitAction(PENDING_MISDEAL, TURN));
        assertEquals(STOP, Crupier.unlockWaitAction(PENDING_MISDEAL, deferred));
        assertEquals(STOP, Crupier.unlockWaitAction(PENDING_MISDEAL, rabbit));
        assertEquals(STOP, Crupier.unlockWaitAction(INTERRUPTED, rabbit));
        assertEquals(RECOVER_SIDE_B, Crupier.unlockWaitAction(PENDING_MISDEAL, sideB));
        assertEquals(RECOVER_SIDE_B, Crupier.unlockWaitAction(INTERRUPTED, sideB));
        assertEquals(CONTAIN_FAILURE, Crupier.unlockWaitAction(INTERRUPTED, deferred));
        assertEquals(STOP, Crupier.unlockWaitAction(CLOSED, sideB));
    }

    private static final class Fixture {
        final Crupier dealer = new Crupier();
        final byte[] lock = RistrettoSRA.generateLockScalar();

        Fixture() {
            dealer.active_crypto_ring = new String[]{"host", HELPER};
            dealer.current_hand_id = new byte[CanonicalActionRecord.HAND_ID_BYTES];
            dealer.local_mega_packet = RistrettoSRA.applyCommutativeLock(RistrettoSRA.getGenesisDeck(), lock);
            dealer.peer_k_community.put(HELPER, RistrettoSRA.commitment(lock));
        }

        List<UnlockChainWire.ReqItem> request(int phase) {
            return List.of(new UnlockChainWire.ReqItem(0, offset(phase), List.of("")));
        }

        String contribution(int phase) {
            int start = offset(phase) * 32;
            byte[] point = Arrays.copyOfRange(dealer.local_mega_packet, start, start + 32);
            var contribution = DealChain.extend(point, "", dealer.peer_k_community, HELPER, lock);
            assertNotNull(contribution);
            return contribution.wire;
        }

        String response(int id, String contribution) {
            return response(id, 0, contribution);
        }

        String response(int id, int slot, String contribution) {
            String nick = Base64.getEncoder().encodeToString(HELPER.getBytes(StandardCharsets.UTF_8));
            String payload = UnlockChainWire.serializeResp(List.of(
                    new UnlockChainWire.RespItem(slot, List.of(contribution))));
            return "GAME#" + id + "#RESP_SRA_UNLOCK_CHAIN#" + nick + "#" + payload;
        }

        GamePeerController peer(Runnable onSend) {
            return (GamePeerController) Proxy.newProxyInstance(GamePeerController.class.getClassLoader(),
                    new Class<?>[]{GamePeerController.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "isExit" -> false;
                        case "writeGameCommandFromServer" -> {
                            onSend.run();
                            yield false;
                        }
                        default -> throw new AssertionError(method.getName());
                    });
        }

        private int offset(int phase) {
            return Crupier.communitySlotRange(phase, dealer.active_crypto_ring.length)[0];
        }
    }
}
