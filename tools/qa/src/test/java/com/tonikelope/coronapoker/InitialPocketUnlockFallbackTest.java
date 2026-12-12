/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker;

import com.tonikelope.coronapoker.core.game.GamePeerController;
import com.tonikelope.coronapoker.crypto.DealChain;
import com.tonikelope.coronapoker.crypto.RistrettoSRA;
import com.tonikelope.coronapoker.crypto.UnlockChainWire;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InitialPocketUnlockFallbackTest {
    private static final String HELPER = "helper";
    private static final int HELPER_SLOT = 1;
    private static final int STRADDLER_SLOT = 2;

    @Test
    void storedKeyOfAlreadyExitedHelperSkipsBothExcludedSlots() {
        var fixture = new Fixture();
        var request = new AtomicReference<String>();
        assertTrue(fixture.dealer.extendInitialRemotePocketChains(fixture.chains, fixture.ring,
                HELPER_SLOT, STRADDLER_SLOT, fixture.peer(true, request)));
        assertNull(request.get());
        fixture.assertExtended(0);
        fixture.assertEmpty(HELPER_SLOT);
        fixture.assertEmpty(STRADDLER_SLOT);
    }

    @Test
    void helperExitingAfterTheRequestUsesTheSameDeferredSlotRule() {
        var fixture = new Fixture();
        var request = new AtomicReference<String>();
        assertTrue(fixture.dealer.extendInitialRemotePocketChains(fixture.chains, fixture.ring,
                HELPER_SLOT, STRADDLER_SLOT, fixture.peer(false, request)));
        assertNotNull(request.get());
        String[] parts = request.get().split("#", -1);
        assertEquals("REQ_SRA_UNLOCK_CHAIN", parts[2]);
        assertEquals(Integer.toString(Crupier.UNLOCK_PHASE_POCKET), parts[3]);
        var items = UnlockChainWire.parseReq(parts[5]);
        assertNotNull(items);
        assertEquals(1, items.size());
        assertEquals(0, items.get(0).peerIdx);
        assertEquals(0, items.get(0).offsetBase);
        assertEquals(List.of("", ""), items.get(0).chains);
        fixture.assertExtended(0);
        fixture.assertEmpty(HELPER_SLOT);
        fixture.assertEmpty(STRADDLER_SLOT);
    }

    @Test
    void usualDealExtendsEveryRecipientExceptTheSigner() {
        var fixture = new Fixture();
        assertTrue(fixture.dealer.extendInitialRemotePocketChains(fixture.chains, fixture.ring,
                HELPER_SLOT, -1, fixture.peer(true, new AtomicReference<>())));
        fixture.assertExtended(0);
        fixture.assertEmpty(HELPER_SLOT);
        fixture.assertExtended(STRADDLER_SLOT);
    }

    @Test
    void retainedUnlockHasToMatchThePocketCommitmentOfThisHand() {
        byte[] lock = scalar(3);
        byte[] commitment = RistrettoSRA.commitment(lock);
        assertArrayEquals(lock, Crupier.lockForCommittedPocketUnlock(
                RistrettoSRA.getUnlockScalar(lock), commitment));
        // A stored pocket key from another hand and a separate community key.
        assertNull(Crupier.lockForCommittedPocketUnlock(RistrettoSRA.getUnlockScalar(scalar(7)), commitment));
        assertNull(Crupier.lockForCommittedPocketUnlock(RistrettoSRA.getUnlockScalar(scalar(11)), commitment));
        assertNull(Crupier.lockForCommittedPocketUnlock(null, commitment));
        assertNull(Crupier.lockForCommittedPocketUnlock(new byte[32], commitment));
        byte[] nonCanonical = new byte[32];
        Arrays.fill(nonCanonical, (byte) 0xff);
        assertNull(Crupier.lockForCommittedPocketUnlock(nonCanonical, commitment));
        assertNull(Crupier.lockForCommittedPocketUnlock(RistrettoSRA.getUnlockScalar(lock), null));
    }

    private static byte[] scalar(int value) {
        byte[] scalar = new byte[32];
        scalar[0] = (byte) value;
        return scalar;
    }

    private static final class Fixture {
        final Crupier dealer = new Crupier();
        final String[] ring = {"host", HELPER, "straddler"};
        final String[][] chains = {{"", ""}, {"", ""}, {"", ""}};
        final byte[] unlock = RistrettoSRA.getUnlockScalar(scalar(3));

        Fixture() {
            dealer.active_crypto_ring = ring;
            dealer.current_hand_id = new byte[CanonicalActionRecord.HAND_ID_BYTES];
            byte[] deck = Arrays.copyOf(RistrettoSRA.getGenesisDeck(), ring.length * 64);
            for (int i = 0; i < ring.length; i++) {
                byte[] lock = scalar(2 + i);
                dealer.peer_k_pocket.put(ring[i], RistrettoSRA.commitment(lock));
                deck = RistrettoSRA.applyCommutativeLock(deck, lock);
            }
            dealer.local_mega_packet = deck;
        }

        GamePeerController peer(boolean alreadyExited, AtomicReference<String> request) {
            var exited = new AtomicBoolean(alreadyExited);
            return (GamePeerController) Proxy.newProxyInstance(GamePeerController.class.getClassLoader(),
                    new Class<?>[]{GamePeerController.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "isExit" -> exited.get();
                        case "getSra_unlock" -> unlock.clone();
                        case "writeGameCommandFromServer" -> {
                            if (alreadyExited) throw new AssertionError("An exited peer received a request");
                            request.set((String) args[0]);
                            exited.set(true);
                            yield false;
                        }
                        default -> throw new AssertionError(method.getName());
                    });
        }

        void assertEmpty(int slot) {
            assertArrayEquals(new String[]{"", ""}, chains[slot]);
        }

        void assertExtended(int slot) {
            for (int card = 0; card < 2; card++) {
                int offset = slot * 64 + card * 32;
                byte[] point = Arrays.copyOfRange(dealer.local_mega_packet, offset, offset + 32);
                var chain = DealChain.parse(chains[slot][card]);
                assertNotNull(chain);
                assertEquals(1, chain.size());
                assertEquals(HELPER, chain.get(0).nick);
                assertTrue(DealChain.verify(point, chain, dealer.peer_k_pocket));
                assertArrayEquals(RistrettoSRA.applyCommutativeLock(point, unlock), DealChain.tail(point, chain));
            }
        }
    }
}
