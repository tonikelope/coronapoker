package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.Color;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tonikelope.coronapoker.core.LobbyParticipant;
import com.tonikelope.coronapoker.core.LobbySession;
import com.tonikelope.coronapoker.core.game.ActionControlState;
import com.tonikelope.coronapoker.core.game.GameConfigCodecV1;
import com.tonikelope.coronapoker.core.game.MoneyMath;
import com.tonikelope.coronapoker.table.TableCommand;
import com.tonikelope.coronapoker.table.TableRenderer;
import com.tonikelope.coronapoker.table.TableSession;
import com.tonikelope.coronapoker.table.TableSessionSummary;
import com.tonikelope.coronapoker.table.TableSnapshot;
import com.tonikelope.coronapoker.table.TableVisualEvent;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Product-bound GDX scenario driver with a deterministic action gate.
 *
 * <p>It consumes the real peer snapshots/events, keeps the same
 * {@link GdxTableViewState} observed by a production
 * {@link CoronaPokerGdxTable}, and activates that table's controls. The gate
 * can stop one chosen hand at the local decision boundary so a scenario can
 * cut the real socket without adding sleeps or changing dealer timing.</p>
 */
final class GdxScenarioRenderer implements TableRenderer {

    private final TableSession table;
    private final int expectedPlayers;
    private final AtomicReference<CoronaPokerGdxTable> productTable;
    private final LobbySession lobby;
    private final AtomicReference<AutoCloseable> lobbySubscription
            = new AtomicReference<>();
    private final AtomicReference<GdxTableViewState> state
            = new AtomicReference<>();
    private final AtomicReference<TableSessionSummary> summary
            = new AtomicReference<>();
    private final AtomicInteger endedHands = new AtomicInteger();
    private final AtomicLong lastEventSequence = new AtomicLong();
    private final AtomicLong currentHand = new AtomicLong(1L);
    private final AtomicLong gatedHand = new AtomicLong(-1L);
    private final AtomicBoolean gateAtOrAfterHand = new AtomicBoolean();
    private final AtomicReference<TableSnapshot.Street> gatedStreet
            = new AtomicReference<>();
    private final AtomicBoolean gateConsumed = new AtomicBoolean();
    private final AtomicBoolean heldAction = new AtomicBoolean();
    private final AtomicBoolean gateNextAllInTurn = new AtomicBoolean();
    private final AtomicBoolean gateNextRunItTwiceBoard
            = new AtomicBoolean();
    private final AtomicBoolean gateNextHandResult = new AtomicBoolean();
    private final AtomicLong lastGameProgressSequence = new AtomicLong();
    private Runnable firstShowdownCountdown;
    private boolean sawShowdownResult;
    private final AtomicReference<CompletableFuture<Void>>
            heldPresentation = new AtomicReference<>();
    private final AtomicBoolean sawLocalControls = new AtomicBoolean();
    private final AtomicReference<ActionControlState> currentControls
            = new AtomicReference<>();
    private final AtomicBoolean sawRemoteAction = new AtomicBoolean();
    private final AtomicBoolean sawPaused = new AtomicBoolean();
    private final AtomicBoolean resumedAfterPause = new AtomicBoolean();
    private final AtomicLong allInHand = new AtomicLong(-1L);
    private final AtomicBoolean allInAtFirstOpportunity
            = new AtomicBoolean();
    private final AtomicBoolean allInCommandSent = new AtomicBoolean();
    private final AtomicBoolean acceptedLocalAllIn = new AtomicBoolean();
    private final AtomicBoolean sawAllInAction = new AtomicBoolean();
    private final AtomicBoolean sawAllInCinematic = new AtomicBoolean();
    private final AtomicLong runItTwiceSideASequence = new AtomicLong();
    private final AtomicLong runItTwiceSideBSequence = new AtomicLong();
    private final AtomicReference<Double> runItTwiceSideAPot
            = new AtomicReference<>();
    private final AtomicReference<Double> runItTwiceSideBPot
            = new AtomicReference<>();
    private final AtomicReference<String> runItTwiceSideAPrefix
            = new AtomicReference<>();
    private final AtomicReference<String> runItTwiceSideBPrefix
            = new AtomicReference<>();
    private final AtomicBoolean runItTwiceSideASettled
            = new AtomicBoolean();
    private final AtomicBoolean runItTwiceSideBSettled
            = new AtomicBoolean();
    private final AtomicBoolean runItTwiceSideBSettledAtEnd
            = new AtomicBoolean();
    private final AtomicBoolean completedRunItTwice
            = new AtomicBoolean();
    private final List<Integer> runItTwiceSideBDeals
            = new CopyOnWriteArrayList<>();
    private final AtomicLong immediateRebuyHand = new AtomicLong(-1L);
    private final AtomicBoolean immediateRebuyRequested = new AtomicBoolean();
    private final AtomicBoolean foldAutomatically = new AtomicBoolean();
    private final AtomicLong foldHand = new AtomicLong(-1L);
    private final AtomicLong doubleRabbitHand = new AtomicLong(-1L);
    private final AtomicInteger doubleRabbitRequests = new AtomicInteger();
    private final CompletableFuture<Void> tenCentRabbitFeeObserved
            = new CompletableFuture<>();
    private Runnable terminalRabbitPaid;
    private final List<TableVisualEvent.RabbitResult> terminalRabbitResults
            = new java.util.ArrayList<>();
    private boolean terminalRabbitRevealed;
    private final AtomicReference<String> lateRabbitAdmissionNickname
            = new AtomicReference<>();
    private final CompletableFuture<Void> freeRabbitObserved
            = new CompletableFuture<>();
    private final CompletableFuture<Void> lateRabbitSeatRoster
            = new CompletableFuture<>();
    private final Set<String> rabbitHighlightNicknames
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final AtomicLong allInThroughHand = new AtomicLong(-1L);
    private final AtomicBoolean raiseMix = new AtomicBoolean();
    private final AtomicInteger localRaiseSubmissions = new AtomicInteger();
    private final AtomicInteger acceptedRaiseActions = new AtomicInteger();
    private final AtomicBoolean sawLocalSpectator = new AtomicBoolean();
    private final AtomicBoolean returnedAfterSpectating = new AtomicBoolean();
    private final AtomicBoolean sawHotJoinState = new AtomicBoolean();
    private final AtomicReference<TableSnapshot> firstHotJoinState
            = new AtomicReference<>();
    private final AtomicInteger hotJoinStateCount = new AtomicInteger();
    private final AtomicBoolean sawHotJoinTimerStart = new AtomicBoolean();
    private final AtomicBoolean sawBootstrappedFoldedSeat = new AtomicBoolean();
    private final AtomicBoolean sawHotJoinPlayerAction = new AtomicBoolean();
    private final AtomicBoolean sawHotJoinCommunityReveal
            = new AtomicBoolean();
    private final AtomicBoolean sawHotJoinPartialHand
            = new AtomicBoolean();
    private final AtomicBoolean sawHotJoinSettlement = new AtomicBoolean();
    private final Set<String> observedWarmingSeatRosters
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<String> warmingAwaitingAdmission
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.ConcurrentHashMap<String, Double>
            immediateRebuys = new java.util.concurrent.ConcurrentHashMap<>();
    private final AtomicReference<Runnable> afterAllInCommand
            = new AtomicReference<>(() -> { });
    private final AtomicBoolean closed = new AtomicBoolean();
    private final EnumSet<TableSnapshot.Street> streets
            = EnumSet.noneOf(TableSnapshot.Street.class);
    private final List<String> actionTrace = new CopyOnWriteArrayList<>();
    private final Set<Long> allInActionHands
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<String> spectatorsEver
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<String> reactivatedSpectators
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<String, String> departures
            = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<String> reconnectingPlayersEver
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Long> straddleHands
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<Long, List<TableSnapshot.CardSnapshot>> localDeals
            = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, Long> localRevealSequences
            = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, Long> firstActionSequences
            = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, Set<String>> playersAtHandStart
            = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<Long> preparedHandIds
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Long> skippedRecoveredHandIds
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Set<Long> endedHandIds
            = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final AtomicLong lastPreparedHand = new AtomicLong();
    private final AtomicInteger localStraddleDecisions = new AtomicInteger();
    private final AtomicLong localStraddleHand = new AtomicLong(-1L);
    private final AtomicInteger checkedActionLabels = new AtomicInteger();
    private final AtomicInteger checkedTableInfoLabels = new AtomicInteger();
    private final AtomicInteger checkedPotLabels = new AtomicInteger();
    private final AtomicInteger checkedResultLabels = new AtomicInteger();
    private final Map<Integer, String> warmingPublicBoard
            = new TreeMap<>();

    GdxScenarioRenderer(TableSession table, int expectedPlayers) {
        this(table, expectedPlayers, new AtomicReference<>());
    }

    GdxScenarioRenderer(TableSession table, int expectedPlayers,
            AtomicReference<CoronaPokerGdxTable> productTable) {
        this(table, expectedPlayers, productTable, null);
    }

    GdxScenarioRenderer(TableSession table, int expectedPlayers,
            AtomicReference<CoronaPokerGdxTable> productTable,
            LobbySession lobby) {
        this.table = table;
        this.expectedPlayers = expectedPlayers;
        this.productTable = productTable;
        this.lobby = lobby;
    }

    void onFirstShowdownCountdown(Runnable callback) {
        firstShowdownCountdown = callback;
    }

    void gateActionOnHand(long handId) {
        gatedHand.set(handId);
        gateAtOrAfterHand.set(false);
        gatedStreet.set(null);
        gateConsumed.set(false);
        heldAction.set(false);
    }

    void gateActionAtOrAfterHand(long handId) {
        gatedHand.set(handId);
        gateAtOrAfterHand.set(true);
        gatedStreet.set(null);
        gateConsumed.set(false);
        heldAction.set(false);
    }

    void gateActionOnStreet(long handId, TableSnapshot.Street street) {
        gatedHand.set(handId);
        gateAtOrAfterHand.set(false);
        gatedStreet.set(street);
        gateConsumed.set(false);
        heldAction.set(false);
    }

    /**
     * Holds the first local action on {@code street} at or after
     * {@code handId}. This is intentionally distinct from the exact-hand gate:
     * a legal poker hand can finish before reaching the requested street, so
     * bootstrap scenarios must advance to the next hand instead of waiting for
     * an event that can no longer occur.
     */
    void gateActionOnStreetAtOrAfterHand(long handId,
            TableSnapshot.Street street) {
        gatedHand.set(handId);
        gateAtOrAfterHand.set(true);
        gatedStreet.set(street);
        gateConsumed.set(false);
        heldAction.set(false);
    }

    void allInOnHand(long handId) {
        allInOnHand(handId, () -> { });
    }

    void allInOnHand(long handId, Runnable postAction) {
        allInHand.set(handId);
        allInCommandSent.set(false);
        acceptedLocalAllIn.set(false);
        afterAllInCommand.set(postAction);
    }

    void allInAtFirstOpportunity() {
        allInAtFirstOpportunity.set(true);
        allInCommandSent.set(false);
        acceptedLocalAllIn.set(false);
    }

    void requestImmediateRebuyOnHand(long handId) {
        immediateRebuyHand.set(handId);
        immediateRebuyRequested.set(false);
    }

    void requestImmediateRebuyNow() {
        if (immediateRebuyRequested.compareAndSet(false, true)) {
            table.commands().submit(new TableCommand.ToggleImmediateRebuy());
        }
    }

    void foldAutomatically(boolean enabled) {
        foldAutomatically.set(enabled);
    }

    void foldOnHand(long handId) {
        foldHand.set(handId);
    }

    void requestTwoRabbitCardsOnHand(long handId) {
        doubleRabbitHand.set(handId);
        doubleRabbitRequests.set(0);
    }

    void expectTerminalRabbit(Runnable paidFeeObserved) {
        terminalRabbitPaid = paidFeeObserved;
    }

    void deferSecondRabbitUntilAdmission(String nickname) {
        lateRabbitAdmissionNickname.set(nickname);
    }

    void releaseLateRabbitSeatRoster() {
        lateRabbitSeatRoster.complete(null);
    }

    boolean sawTenCentRabbitFee() {
        return tenCentRabbitFeeObserved.isDone();
    }

    void enableRaiseMix() {
        raiseMix.set(true);
    }

    void enableAllInEveryHand() {
        allInThroughHand(Long.MAX_VALUE);
    }

    void allInThroughHand(long lastHand) {
        allInThroughHand.set(lastHand);
        allInCommandSent.set(false);
    }

    void gateOnNextAllInTurn() {
        gateNextAllInTurn.set(true);
        heldPresentation.set(null);
    }

    void gateOnNextRunItTwiceBoard() {
        gateNextRunItTwiceBoard.set(true);
        heldPresentation.set(null);
    }

    void gateOnNextHandResult() {
        gateNextHandResult.set(true);
        heldPresentation.set(null);
    }

    @Override
    public synchronized CompletionStage<Void> open(TableSnapshot initialState) {
        GdxTableViewState projection = new GdxTableViewState(initialState);
        state.set(projection);
        productTable.set(new CoronaPokerGdxTable(60, projection,
                table.commands(), () -> { }, new GdxGameLogSink(), null,
                lobby));
        if (lobby != null) {
            lobbySubscription.set(lobby.subscribe(ignored -> {
                GdxTableViewState current = state.get();
                if (current != null && !closed.get()) {
                    observeLiveConnectivity(current.snapshot());
                }
            }));
        }
        observeLiveConnectivity(initialState);
        streets.add(initialState.street());
        rememberSpectatorTransitions(initialState);
        assertCanonicalPlayerPresentation(initialState, projection, null);
        if (initialState.players().stream().anyMatch(player
                -> !player.spectator() && !player.exited()
                && player.decision() == TableSnapshot.Decision.FOLD)) {
            sawBootstrappedFoldedSeat.set(true);
        }
        initialState.players().stream()
                .filter(player -> player.nickname().equals(
                        initialState.localNickname()))
                .findFirst()
                .filter(TableSnapshot.PlayerSnapshot::spectator)
                .ifPresent(ignored -> sawLocalSpectator.set(true));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public synchronized CompletionStage<Void> render(TableVisualEvent event) {
        assertFalse(closed.get(), "event arrived after CloseTable: " + event);
        long previousSequence = lastEventSequence.getAndSet(event.sequence());
        assertTrue(event.sequence() > previousSequence,
                "GDX event sequence must increase strictly: previous="
                + previousSequence + ", current=" + event.sequence());
        GdxTableViewState projection = state.get();
        assertNotNull(projection, "renderer must open before events arrive");
        if (event instanceof TableVisualEvent.HandBoundary
                || event instanceof TableVisualEvent.Shuffle
                || event instanceof TableVisualEvent.DealHoleCard
                || event instanceof TableVisualEvent.RevealCommunityCards
                || event instanceof TableVisualEvent.PlayerAction
                || event instanceof TableVisualEvent.HandResult) {
            lastGameProgressSequence.set(event.sequence());
        }
        if (event instanceof TableVisualEvent.HotJoinState
                || event instanceof TableVisualEvent.PreparationStatus) {
            // Exercise the production scene cut-over itself. Previous scenarios
            // updated only this test projection while the CoronaPokerGdxTable
            // instance never consumed HOTJOIN_STATE, allowing renderer bugs to
            // pass behind a correct model assertion.
            CompletableFuture<Void> applied = new CompletableFuture<>();
            productTable().acceptEvent(event, applied);
            assertTrue(applied.isDone()
                    && !applied.isCompletedExceptionally(),
                    "product GDX table did not accept the authoritative event");
            if (event instanceof TableVisualEvent.HotJoinState) {
                assertFalse(productTable().hasActivePreparationOverlay(),
                        "HOTJOIN_STATE left PREPARANDO CRUPIER blocking the live table");
            }
        } else {
            projection.apply(event);
        }
        if (event instanceof TableVisualEvent.HotJoinState hotJoinState) {
            assertTrue(firstHotJoinState.compareAndSet(null,
                    hotJoinState.snapshot()),
                    "CALENTANDO must receive one bootstrap snapshot only");
            sawHotJoinState.set(true);
            assertEquals(1, hotJoinStateCount.incrementAndGet(),
                    "CALENTANDO must receive one bootstrap snapshot only");
            if (hotJoinState.snapshot().players().stream().anyMatch(player
                    -> !player.spectator() && !player.exited()
                    && player.decision() == TableSnapshot.Decision.FOLD)) {
                sawBootstrappedFoldedSeat.set(true);
            }
            seedRunItTwiceBoardFromHotJoin(hotJoinState);
        } else if (sawHotJoinState.get()
                && event instanceof TableVisualEvent.TurnTimer timer
                && timer.phase() == TableVisualEvent.TurnTimer.Phase.START) {
            sawHotJoinTimerStart.set(true);
        }
        if (sawHotJoinState.get()) {
            assertFalse(productTable().hasActivePreparationOverlay(),
                    "a later event restored PREPARANDO CRUPIER over the live table");
        }
        assertProjectedLabelContract(event, projection);
        if (firstShowdownCountdown != null) {
            sawShowdownResult |= event instanceof TableVisualEvent.HandResult;
            if (sawShowdownResult && event instanceof TableVisualEvent.SharedProgress progress
                    && progress.mode() == TableVisualEvent.SharedProgress.Mode.COUNTDOWN) {
                firstShowdownCountdown.run();
                firstShowdownCountdown = null;
            }
        }
        if (event instanceof TableVisualEvent.HandBoundary boundary) {
            if (boundary.phase()
                    == TableVisualEvent.HandBoundary.Phase.PREPARE) {
                resetCompletedRunItTwiceHand();
                long previousHand = lastPreparedHand.getAndSet(
                        boundary.handId());
                assertTrue(boundary.handId() > 0L,
                        "hand ids must be positive");
                assertTrue(previousHand == 0L
                        || boundary.handId() == previousHand + 1L,
                        "observed hand ids must be consecutive: previous="
                        + previousHand + ", current=" + boundary.handId());
                assertTrue(preparedHandIds.add(boundary.handId()),
                        "duplicate PREPARE for hand " + boundary.handId());
                assertFalse(endedHandIds.contains(boundary.handId()),
                        "PREPARE arrived after END for hand "
                        + boundary.handId());
                currentHand.set(boundary.handId());
                if (boundary.handId() <= allInThroughHand.get()) {
                    allInCommandSent.set(false);
                }
            } else if (boundary.phase()
                    == TableVisualEvent.HandBoundary.Phase.SKIP_RECOVERED) {
                assertTrue(preparedHandIds.contains(boundary.handId()),
                        "SKIP_RECOVERED arrived without PREPARE for hand "
                        + boundary.handId());
                assertFalse(endedHandIds.contains(boundary.handId()),
                        "SKIP_RECOVERED arrived after END for hand "
                        + boundary.handId());
                assertEquals(currentHand.get(), boundary.handId(),
                        "SKIP_RECOVERED closed a different hand than active");
                assertTrue(skippedRecoveredHandIds.add(boundary.handId()),
                        "duplicate SKIP_RECOVERED for hand "
                        + boundary.handId());
            } else if (boundary.phase()
                    == TableVisualEvent.HandBoundary.Phase.END) {
                if (!preparedHandIds.contains(boundary.handId())
                        && sawHotJoinState.get()) {
                    /*
                     * A CALENTANDO bootstrap deliberately starts inside an
                     * already-open hand, so PREPARE predates this renderer.
                     * The exact TableInfo replay establishes the missing
                     * lifecycle baseline before the first relayed END.
                     */
                    assertEquals(projection.handNumber(), boundary.handId(),
                            "mid-hand bootstrap END must match its table status");
                    assertEquals(0L, lastPreparedHand.get(),
                            "only the bootstrap hand may omit PREPARE");
                    assertTrue(preparedHandIds.add(boundary.handId()),
                            "duplicate bootstrap hand " + boundary.handId());
                    lastPreparedHand.set(boundary.handId());
                    currentHand.set(boundary.handId());
                }
                assertTrue(preparedHandIds.contains(boundary.handId()),
                        "END arrived without PREPARE for hand "
                        + boundary.handId());
                assertEquals(currentHand.get(), boundary.handId(),
                        "END closed a different hand than the active one");
                assertTrue(endedHandIds.add(boundary.handId()),
                        "duplicate END for hand " + boundary.handId());
                endedHands.incrementAndGet();
                if (runItTwiceSideBSequence.get() > 0L) {
                    assertTrue(runItTwiceSideBSettled.get(),
                            "RIT END arrived before CARA B paid its winner");
                    assertEquals(0d, projection.snapshot().pot(),
                            "RIT END retained unpaid CARA B chips");
                    assertEquals(runItTwiceSideBPrefix.get(),
                            projection.runItTwicePotPrefix(),
                            "RIT END replaced the settled CARA B label");
                    runItTwiceSideBSettledAtEnd.set(true);
                    completedRunItTwice.set(currentRunItTwiceIsComplete());
                }
            }
        }
        TableSnapshot snapshot = projection.snapshot();
        assertNoLocalRecoveryOverwriteWhileWarming(event, snapshot);
        assertWarmingBoardNeverRegresses(event, snapshot);
        assertWarmingContinuity(snapshot, event);
        observeLiveConnectivity(snapshot);
        if (event instanceof TableVisualEvent.HandBoundary boundary
                && boundary.phase()
                == TableVisualEvent.HandBoundary.Phase.PREPARE) {
            rabbitHighlightNicknames.clear();
            playersAtHandStart.put(boundary.handId(), snapshot.players().stream()
                    .filter(player -> !player.exited())
                    .map(TableSnapshot.PlayerSnapshot::nickname)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet()));
        }
        if (event instanceof TableVisualEvent.RabbitHand rabbit) {
            // The projection applies the Rabbit highlight before invoking the
            // renderer. Record that authority before validating the projected
            // presentation, otherwise the first legitimate RabbitHand frame
            // is indistinguishable from an invented showdown highlight.
            rabbitHighlightNicknames.add(rabbit.nickname());
        }
        if (event instanceof TableVisualEvent.DealHoleCard deal
                && deal.nickname().equals(snapshot.localNickname())) {
            localDeals.computeIfAbsent(currentHand.get(), ignored
                    -> new CopyOnWriteArrayList<>()).add(deal.card());
        }
        if (event instanceof TableVisualEvent.RevealHoleCards reveal
                && reveal.nickname().equals(snapshot.localNickname())
                && reveal.handName().isBlank()) {
            localRevealSequences.putIfAbsent(currentHand.get(),
                    reveal.sequence());
        }
        if (event instanceof TableVisualEvent.PositionRotation rotation
                && rotation.transfers().stream().anyMatch(transfer
                -> transfer.position() == TableSnapshot.Position.STRADDLE
                || transfer.position()
                == TableSnapshot.Position.DEALER_STRADDLE)) {
            straddleHands.add(currentHand.get());
        }
        rememberSpectatorTransitions(snapshot);
        assertCanonicalPlayerPresentation(snapshot, projection, event);
        TableSnapshot.PlayerSnapshot local = snapshot.players().stream()
                .filter(player -> player.nickname().equals(
                        snapshot.localNickname()))
                .findFirst().orElse(null);
        if (sawHotJoinState.get() && local != null && local.spectator()
                && event instanceof TableVisualEvent.PlayerAction) {
            sawHotJoinPlayerAction.set(true);
        }
        if (sawHotJoinState.get() && local != null && local.spectator()
                && event instanceof TableVisualEvent.RevealCommunityCards
                        reveal) {
            for (int offset = 0; offset < reveal.cards().size(); offset++) {
                TableSnapshot.CardSnapshot projected = snapshot
                        .communityCards().get(reveal.firstSlot() + offset);
                assertTrue(projected.faceUp() && !projected.code().isBlank(),
                        "warming reveal was not projected as an ordinary "
                        + "face-up community card");
            }
            sawHotJoinCommunityReveal.set(true);
        }
        if (sawHotJoinState.get() && local != null && local.spectator()
                && event instanceof TableVisualEvent.PartialHand) {
            sawHotJoinPartialHand.set(true);
        }
        if (sawHotJoinState.get() && local != null && local.spectator()
                && (event instanceof TableVisualEvent.Payout
                || event instanceof TableVisualEvent.PayoutBatch)) {
            sawHotJoinSettlement.set(true);
        }
        if (local != null && local.spectator()) {
            sawLocalSpectator.set(true);
            if (currentHand.get() == immediateRebuyHand.get()
                    && immediateRebuyRequested.compareAndSet(false, true)) {
                table.commands().submit(
                        new TableCommand.ToggleImmediateRebuy());
            }
        } else if (local != null && sawLocalSpectator.get()
                && immediateRebuyRequested.get()) {
            returnedAfterSpectating.set(true);
        }
        if (snapshot.paused()) {
            sawPaused.set(true);
        } else if (sawPaused.get()) {
            resumedAfterPause.set(true);
        }
        streets.add(snapshot.street());
        assertFalse(snapshot.localNickname().isBlank());
        assertTrue(snapshot.pot() >= 0d);
        assertTrue(snapshot.players().stream().allMatch(player ->
                player.stack() >= 0d && player.streetBet() >= 0d
                        && player.potContribution() >= 0d));

        if (event instanceof TableVisualEvent.Cinematic cinematic
                && cinematic.type() == TableVisualEvent.Cinematic.Type.ALL_IN
                && cinematic.phase()
                == TableVisualEvent.Cinematic.Phase.START) {
            sawAllInCinematic.set(true);
        }
        if (event instanceof TableVisualEvent.ActionControls controls
                && (controls.state().callAction()
                != ActionControlState.CallAction.DISABLED
                || controls.state().allInEnabled())) {
            currentControls.set(controls.state());
            firstActionSequences.putIfAbsent(currentHand.get(),
                    event.sequence());
            assertEquals(snapshot.localNickname(), snapshot.currentTurnNickname(),
                    "GDX controls may only activate for the local turn");
            sawLocalControls.set(true);
            if (!gateConsumed.get()
                    && (gatedHand.get() == currentHand.get()
                    || (gateAtOrAfterHand.get()
                    && currentHand.get() >= gatedHand.get()))
                    && (gatedStreet.get() == null
                    || gatedStreet.get() == snapshot.street())) {
                heldAction.set(true);
                return CompletableFuture.completedFuture(null);
            }
            if (raiseMix.get()
                    && controls.state().raiseAction()
                    != ActionControlState.RaiseAction.DISABLED
                    && localRaiseSubmissions.getAndIncrement() < 2) {
                assertTrue(productTable().activateBetAction(),
                        "native GDX raise-mix control did not submit");
            } else if ((foldAutomatically.get()
                    || foldHand.get() == currentHand.get())
                    && controls.state().foldEnabled()) {
                assertTrue(productTable().activateFoldAction(),
                        "native GDX fold control did not submit");
                foldHand.compareAndSet(currentHand.get(), -1L);
                if (controls.state().callAction()
                        == ActionControlState.CallAction.CHECK) {
                    assertTrue(productTable().resolveActiveDialogChoice(true),
                            "native GDX free-fold confirmation did not resolve");
                }
            } else if ((allInAtFirstOpportunity.get()
                    || currentHand.get() <= allInThroughHand.get()
                    || allInHand.get() == currentHand.get())
                    && controls.state().allInEnabled()
                    && allInCommandSent.compareAndSet(false, true)) {
                assertTrue(productTable().activateAllInAction(),
                        "native GDX ALL-IN control did not arm");
                assertTrue(productTable().activateAllInAction(),
                        "native GDX ALL-IN control did not submit");
                allInAtFirstOpportunity.set(false);
                afterAllInCommand.get().run();
            } else if (controls.state().callAction()
                    != ActionControlState.CallAction.DISABLED) {
                assertTrue(productTable().activateCheckOrCallAction(),
                        "native GDX check/call control did not submit");
            } else {
                assertTrue(productTable().activateAllInAction(),
                        "native GDX fallback ALL-IN control did not arm");
                assertTrue(productTable().activateAllInAction(),
                        "native GDX fallback ALL-IN control did not submit");
            }
        } else if (event instanceof TableVisualEvent.PlayerAction action) {
            actionTrace.add(currentHand.get() + ":" + snapshot.street() + ":"
                    + action.nickname() + ":" + action.kind() + ":"
                    + action.amount() + ":" + action.contributionDelta());
            if (action.kind()
                    == TableVisualEvent.PlayerAction.ActionKind.ALL_IN) {
                sawAllInAction.set(true);
                allInActionHands.add(currentHand.get());
            }
            if (action.kind() == TableVisualEvent.PlayerAction.ActionKind.BET
                    || action.kind()
                    == TableVisualEvent.PlayerAction.ActionKind.RAISE
                    || action.kind()
                    == TableVisualEvent.PlayerAction.ActionKind.RERAISE) {
                acceptedRaiseActions.incrementAndGet();
            }
            if (!action.nickname().equals(snapshot.localNickname())) {
                sawRemoteAction.set(true);
            } else if (action.kind()
                    == TableVisualEvent.PlayerAction.ActionKind.ALL_IN) {
                acceptedLocalAllIn.set(true);
            }
        } else if (event instanceof TableVisualEvent.PlayerDeparture departure) {
            departures.put(departure.nickname(), departure.label());
        } else if (event instanceof TableVisualEvent.ImmediateRebuyStatus status) {
            if (status.enabled()) {
                immediateRebuys.put(status.nickname(), status.amount());
            } else {
                immediateRebuys.remove(status.nickname());
            }
        } else if (event instanceof TableVisualEvent.RunItTwiceBoard board) {
            assertTrue(board.potAmount() > 0d,
                    "each RIT board must project a positive half-pot");
            String tag = presentationText().translate(board.side()
                    == TableVisualEvent.RunItTwiceBoard.Side.A
                            ? "runittwice.pot_label_a"
                            : "runittwice.pot_label_b");
            assertEquals(presentationText().translate(
                    "runittwice.pot_label_full", tag), board.potPrefix(),
                    "RIT board label must match the visible GDX caption");
            assertEquals(board.potAmount(), projection.snapshot().pot(),
                    "RIT board amount was not projected into the HUD");
            assertEquals(board.potPrefix(), projection.runItTwicePotPrefix(),
                    "RIT board prefix was not projected into the HUD");
            if (board.side() == TableVisualEvent.RunItTwiceBoard.Side.A) {
                runItTwiceSideASequence.compareAndSet(0L, board.sequence());
                runItTwiceSideAPot.compareAndSet(null, board.potAmount());
                runItTwiceSideAPrefix.compareAndSet(null,
                        board.potPrefix());
            } else {
                assertTrue(runItTwiceSideASettled.get(),
                        "CARA B started before CARA A paid its winner");
                runItTwiceSideBSequence.compareAndSet(0L, board.sequence());
                runItTwiceSideBPot.compareAndSet(null, board.potAmount());
                runItTwiceSideBPrefix.compareAndSet(null,
                        board.potPrefix());
            }
        } else if (event instanceof TableVisualEvent.Payout payout
                && runItTwiceSideASequence.get() > 0L) {
            assertEquals(0, endedHands.get(),
                    "RIT payout arrived after the hand had already ended");
            if (runItTwiceSideBSequence.get() == 0L) {
                assertEquals(runItTwiceSideAPrefix.get(),
                        projection.runItTwicePotPrefix(),
                        "CARA A payout lost its board label");
                if (payout.potAfter() == 0d) {
                    runItTwiceSideASettled.set(true);
                }
            } else {
                assertEquals(runItTwiceSideBPrefix.get(),
                        projection.runItTwicePotPrefix(),
                        "CARA B payout lost its board label");
                if (payout.potAfter() == 0d) {
                    runItTwiceSideBSettled.set(true);
                }
            }
        } else if (event instanceof TableVisualEvent.PayoutBatch payout
                && runItTwiceSideASequence.get() > 0L) {
            assertEquals(0, endedHands.get(),
                    "RIT payout arrived after the hand had already ended");
            if (runItTwiceSideBSequence.get() == 0L) {
                assertEquals(runItTwiceSideAPrefix.get(),
                        projection.runItTwicePotPrefix(),
                        "CARA A payout lost its board label");
                runItTwiceSideASettled.set(true);
            } else {
                assertEquals(runItTwiceSideBPrefix.get(),
                        projection.runItTwicePotPrefix(),
                        "CARA B payout lost its board label");
                runItTwiceSideBSettled.set(true);
            }
        } else if (event instanceof TableVisualEvent.DealCommunityCard deal
                && runItTwiceSideBSequence.get() > 0L
                && deal.sequence() > runItTwiceSideBSequence.get()) {
            runItTwiceSideBDeals.add(deal.slot());
        } else if (event instanceof TableVisualEvent.RabbitCards rabbit
                && rabbit.requestable()
                && doubleRabbitHand.get() == currentHand.get()
                && doubleRabbitRequests.compareAndSet(0, 1)) {
            table.commands().submit(new TableCommand.RequestRabbit());
        } else if (event instanceof TableVisualEvent.RabbitResult rabbit) {
            if (doubleRabbitHand.get() == currentHand.get()) {
                if (lateRabbitAdmissionNickname.get() == null) {
                    if (doubleRabbitRequests.compareAndSet(1, 2)) {
                        table.commands().submit(new TableCommand.RequestRabbit());
                    }
                } else if (doubleRabbitRequests.get() == 1) {
                    assertEquals(0L, Math.round(rabbit.fee() * 100d),
                            "the first Rabbit in this fixture must be free");
                    freeRabbitObserved.complete(null);
                }
            }
            if (terminalRabbitPaid != null) {
                assertEquals(1L, currentHand.get());
                assertTrue(projection.lastHand(), "Rabbit was not on the final hand");
                assertEquals(0, endedHands.get(), "Rabbit arrived after hand close");
                assertEquals("server", rabbit.nickname());
                int count = terminalRabbitResults.size() + 1;
                assertTrue(count <= 2, "unexpected extra terminal Rabbit request");
                assertEquals(count, rabbit.requestCount());
                long fee = Math.round(rabbit.fee() * 100d);
                assertEquals(count == 1 ? 0L : 10L, fee);
                terminalRabbitResults.add(rabbit);
                if (fee == 10L) terminalRabbitPaid.run();
            }
            if (Math.round(rabbit.fee() * 100d) == 10L) {
                tenCentRabbitFeeObserved.complete(null);
            }
        } else if (event instanceof TableVisualEvent.CloseTable close) {
            summary.set(close.summary());
            closed.set(true);
        }
        if (terminalRabbitPaid != null && event instanceof TableVisualEvent.RabbitCards rabbit
                && rabbit.cards().stream().anyMatch(card -> card.card().faceUp()
                        && !card.card().code().isBlank())) {
            terminalRabbitRevealed = true;
        }
        if (terminalRabbitPaid == null && event instanceof TableVisualEvent.PayoutBatch
                && currentHand.get() == doubleRabbitHand.get()) {
            // The carry fixture needs the paid request to finish within the
            // previous hand's fee window, before the next balances are sealed.
            return lateRabbitAdmissionNickname.get() == null
                    ? tenCentRabbitFeeObserved : freeRabbitObserved;
        }
        String admittedNickname = lateRabbitAdmissionNickname.get();
        if (admittedNickname != null && freeRabbitObserved.isDone()
                && event instanceof TableVisualEvent.SeatRoster roster
                && roster.players().stream().anyMatch(player
                        -> player.nickname().equals(admittedNickname)
                        && player.active() && !player.warming()
                        && !player.spectator() && !player.exited())
                && doubleRabbitRequests.compareAndSet(1, 2)) {
            // The admission roster is awaited after START has sealed the
            // balances and before the dealer clears the previous Rabbit ledger.
            table.commands().submit(new TableCommand.RequestRabbit());
            return lateRabbitSeatRoster;
        }
        // The dealer awaits the turn reveal, after publishing the flop's
        // partial result. PartialHand itself is a non-blocking notification.
        if (event instanceof TableVisualEvent.RevealCommunityCards reveal
                && reveal.street() == TableSnapshot.Street.TURN
                && gateNextAllInTurn.compareAndSet(true, false)) {
            assertEquals(1L, currentHand.get(), "expected the first all-in runout");
            assertTrue(hasPublicAllInPresentation(snapshot),
                    "the turn gate must hold the public all-in presentation");
            CompletableFuture<Void> gate = new CompletableFuture<>();
            assertTrue(heldPresentation.compareAndSet(null, gate),
                    "a presentation gate is already active");
            return gate;
        }
        if (event instanceof TableVisualEvent.RunItTwiceBoard
                && gateNextRunItTwiceBoard.compareAndSet(true, false)) {
            CompletableFuture<Void> gate = new CompletableFuture<>();
            assertTrue(heldPresentation.compareAndSet(null, gate),
                    "a presentation gate is already active");
            return gate;
        }
        if (event instanceof TableVisualEvent.HandResult
                && gateNextHandResult.compareAndSet(true, false)) {
            CompletableFuture<Void> gate = new CompletableFuture<>();
            assertTrue(heldPresentation.compareAndSet(null, gate),
                    "a presentation gate is already active");
            return gate;
        }
        return CompletableFuture.completedFuture(null);
    }

    /**
     * Once a public community card is face-up for CALENTANDO, no delayed deal
     * or bootstrap frame may cover or remove it again inside the same board.
     */
    private void assertWarmingBoardNeverRegresses(TableVisualEvent event,
            TableSnapshot snapshot) {
        TableSnapshot.PlayerSnapshot local = snapshot.players().stream()
                .filter(player -> player.nickname().equals(
                        snapshot.localNickname()))
                .findFirst().orElse(null);
        if ((event instanceof TableVisualEvent.HandBoundary boundary
                && boundary.phase()
                == TableVisualEvent.HandBoundary.Phase.PREPARE)
                || event instanceof TableVisualEvent.RunItTwiceBoard) {
            warmingPublicBoard.clear();
        }
        if (!sawHotJoinState.get() || local == null || !local.spectator()) {
            return;
        }
        List<TableSnapshot.CardSnapshot> board = snapshot.communityCards();
        for (Map.Entry<Integer, String> revealed
                : warmingPublicBoard.entrySet()) {
            int slot = revealed.getKey();
            assertTrue(slot < board.size(),
                    "warming public board lost slot " + slot);
            TableSnapshot.CardSnapshot card = board.get(slot);
            assertTrue(card.visible() && card.faceUp()
                    && revealed.getValue().equals(card.code()),
                    "warming public board regressed at slot " + slot
                    + ": expected " + revealed.getValue() + " but saw "
                    + card);
        }
        for (int slot = 0; slot < board.size(); slot++) {
            TableSnapshot.CardSnapshot card = board.get(slot);
            if (card.visible() && card.faceUp() && !card.code().isBlank()) {
                warmingPublicBoard.putIfAbsent(slot, card.code());
            }
        }
    }

    private void assertNoLocalRecoveryOverwriteWhileWarming(
            TableVisualEvent event, TableSnapshot snapshot) {
        if (!sawHotJoinState.get()) return;
        TableSnapshot.PlayerSnapshot local = snapshot.players().stream()
                .filter(player -> player.nickname().equals(
                        snapshot.localNickname()))
                .findFirst().orElse(null);
        if (local != null && local.warming()
                && event instanceof TableVisualEvent.HandBoundary boundary) {
            assertTrue(boundary.phase()
                    != TableVisualEvent.HandBoundary.Phase.PREPARE
                    && boundary.phase()
                    != TableVisualEvent.HandBoundary.Phase.SKIP_RECOVERED,
                    "local recovery boundary overwrote the authoritative "
                    + "CALENTANDO presentation: " + boundary.phase());
        }
    }

    void releaseHeldAction() {
        if (heldAction.compareAndSet(true, false)) {
            gateConsumed.set(true);
            submitLegalHeldAction("gated");
        }
    }

    private void submitLegalHeldAction(String context) {
        if (foldHand.get() == currentHand.get()
                && productTable().activateFoldAction()) {
            foldHand.compareAndSet(currentHand.get(), -1L);
            ActionControlState controls = currentControls.get();
            if (controls != null && controls.callAction()
                    == ActionControlState.CallAction.CHECK) {
                assertTrue(productTable().resolveActiveDialogChoice(true),
                        "native GDX gated free-fold confirmation did not resolve");
            }
            return;
        }
        if (productTable().activateCheckOrCallAction()) return;
        assertTrue(productTable().activateAllInAction(),
                "native GDX " + context + " fallback ALL-IN did not arm");
        assertTrue(productTable().activateAllInAction(),
                "native GDX " + context + " fallback ALL-IN did not submit");
    }

    boolean hasHeldPresentation() {
        CompletableFuture<Void> gate = heldPresentation.get();
        return gate != null && !gate.isDone();
    }

    void releaseHeldPresentation() {
        CompletableFuture<Void> gate = heldPresentation.get();
        if (gate == null || !gate.complete(null)) {
            throw new AssertionError("no held GDX presentation event");
        }
    }

    void submitHeldAllIn(Runnable postAction) {
        if (!heldAction.compareAndSet(true, false)) {
            throw new AssertionError("no held GDX action for ordered all-in");
        }
        gateConsumed.set(true);
        allInCommandSent.set(true);
        assertTrue(productTable().activateAllInAction(),
                "native GDX ordered ALL-IN control did not arm");
        assertTrue(productTable().activateAllInAction(),
                "native GDX ordered ALL-IN control did not submit");
        postAction.run();
    }

    void releaseHeldActionAndGate(long nextHand,
            TableSnapshot.Street nextStreet) {
        if (heldAction.compareAndSet(true, false)) {
            gatedHand.set(nextHand);
            gatedStreet.set(nextStreet);
            gateConsumed.set(false);
            submitLegalHeldAction("chained");
        }
    }

    CoronaPokerGdxTable productTable() {
        CoronaPokerGdxTable current = productTable.get();
        assertNotNull(current, "native GDX table must be created on open");
        return current;
    }

    boolean hasHeldAction() {
        return heldAction.get();
    }

    boolean nativeCheckOrCallReady() {
        return productTable().canActivateCheckOrCallAction();
    }

    int acceptedRaiseActions() {
        return acceptedRaiseActions.get();
    }

    boolean isClosed() {
        return closed.get();
    }

    boolean hasAcceptedLocalAllIn() {
        return acceptedLocalAllIn.get();
    }

    boolean sawAllInCinematic() {
        return sawAllInCinematic.get();
    }

    boolean sawAllInAction() {
        return sawAllInAction.get();
    }

    boolean sawAllInOnEveryHand(int expectedHands) {
        for (long hand = 1L; hand <= expectedHands; hand++) {
            if (!allInActionHands.contains(hand)) {
                return false;
            }
        }
        return true;
    }

    boolean completedRunItTwiceBoards() {
        return completedRunItTwice.get() || currentRunItTwiceIsComplete();
    }

    private boolean currentRunItTwiceIsComplete() {
        return runItTwiceSideASequence.get() > 0L
                && runItTwiceSideBSequence.get()
                > runItTwiceSideASequence.get()
                && runItTwiceSideAPot.get() != null
                && runItTwiceSideBPot.get() != null
                && runItTwiceSideAPrefix.get() != null
                && runItTwiceSideBPrefix.get() != null
                && !runItTwiceSideAPrefix.get().equals(
                        runItTwiceSideBPrefix.get())
                && runItTwiceSideASettled.get()
                && runItTwiceSideBSettled.get()
                && runItTwiceSideBSettledAtEnd.get()
                && runItTwiceSideBDeals.equals(List.of(0, 1, 2, 3, 4));
    }

    private void resetCompletedRunItTwiceHand() {
        if (!runItTwiceSideBSettledAtEnd.get()) {
            return;
        }
        runItTwiceSideASequence.set(0L);
        runItTwiceSideBSequence.set(0L);
        runItTwiceSideAPot.set(null);
        runItTwiceSideBPot.set(null);
        runItTwiceSideAPrefix.set(null);
        runItTwiceSideBPrefix.set(null);
        runItTwiceSideASettled.set(false);
        runItTwiceSideBSettled.set(false);
        runItTwiceSideBSettledAtEnd.set(false);
        runItTwiceSideBDeals.clear();
    }

    /**
     * Shared oracle for every real GDX scenario.  Besides state/accounting,
     * assert the semantic text that the product table can actually paint.
     * This prevents a valid event sequence from hiding broken labels such as
     * "CoronaBot$4 ALL IN (...)" or a zero-valued CARA B pot.
     */
    private void assertProjectedLabelContract(TableVisualEvent event,
            GdxTableViewState projection) {
        GdxFunctionalLabelOracle.assertProjectedLabelContract(event,
                projection, presentationText());
        if (event instanceof TableVisualEvent.PlayerAction action) {
            checkedActionLabels.incrementAndGet();
        } else if (event instanceof TableVisualEvent.HandResult result) {
            checkedResultLabels.incrementAndGet();
        } else if (event instanceof TableVisualEvent.TableInfo info) {
            checkedTableInfoLabels.incrementAndGet();
        }
        checkedPotLabels.incrementAndGet();
    }

    private GdxGameText presentationText() {
        CoronaPokerGdxTable table = productTable.get();
        return table == null ? new GdxGameText("es")
                : table.presentationText();
    }

    boolean sawLocalSpectator() {
        return sawLocalSpectator.get();
    }

    List<String> actionTrace() {
        return List.copyOf(actionTrace);
    }

    boolean sawPlayerAction(String nickname,
            TableVisualEvent.PlayerAction.ActionKind kind) {
        String token = ":" + nickname + ":" + kind + ":";
        return actionTrace.stream().anyMatch(entry -> entry.contains(token));
    }

    String foldGameLogPrefix(String nickname) {
        return nickname + " "
                + presentationText().translate("action.label.fold2") + " (";
    }

    boolean requestedImmediateRebuy() {
        return immediateRebuyRequested.get();
    }

    boolean returnedAfterSpectating() {
        return returnedAfterSpectating.get();
    }

    boolean sawHotJoinState() {
        return sawHotJoinState.get();
    }

    int hotJoinStateCount() {
        return hotJoinStateCount.get();
    }

    boolean sawHotJoinTimerStart() {
        return sawHotJoinTimerStart.get();
    }

    boolean sawHotJoinPlayerAction() {
        return sawHotJoinPlayerAction.get();
    }

    boolean sawHotJoinCommunityReveal() {
        return sawHotJoinCommunityReveal.get();
    }

    boolean firstCommunityCardsAreFaceUp(int count) {
        GdxTableViewState projection = state.get();
        if (projection == null || count < 0
                || projection.snapshot().communityCards().size() < count) {
            return false;
        }
        return projection.snapshot().communityCards().subList(0, count)
                .stream().allMatch(card -> card.visible()
                && card.faceUp() && !card.code().isBlank());
    }

    boolean firstHotJoinCommunityCardsAreFaceUp(int count) {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null || count < 0
                || snapshot.communityCards().size() < count) {
            return false;
        }
        return snapshot.communityCards().subList(0, count).stream()
                .allMatch(card -> card.visible() && card.faceUp()
                && !card.code().isBlank())
                && productTable().hasRestingCommunityCards(count, true);
    }

    boolean firstHotJoinPendingCommunityCardsAreSafeBacks(int firstSlot) {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null || firstSlot < 0
                || snapshot.communityCards().size() <= firstSlot) {
            return false;
        }
        int count = snapshot.communityCards().size() - firstSlot;
        return snapshot.communityCards().subList(firstSlot,
                snapshot.communityCards().size()).stream().allMatch(card
                        -> card.visible() && !card.faceUp()
                        && card.code().isBlank())
                && productTable().hasRestingCommunityCards(firstSlot, count,
                        false);
    }

    boolean firstHotJoinRemoteCardSlotsAreSafeBacks() {
        TableSnapshot snapshot = firstHotJoinState.get();
        return snapshot != null && activeRemoteCardSlotsAreSafeBacks(snapshot);
    }

    boolean firstHotJoinStateIsPaused() {
        TableSnapshot snapshot = firstHotJoinState.get();
        return snapshot != null && snapshot.paused();
    }

    String firstHotJoinPublicFingerprint() {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null) return "missing";
        String cards = snapshot.communityCards().stream()
                .map(card -> card.code() + ':' + card.visible() + ':'
                + card.faceUp())
                .collect(java.util.stream.Collectors.joining(","));
        String players = snapshot.players().stream()
                .filter(player -> !player.warming())
                .sorted(java.util.Comparator.comparing(
                        TableSnapshot.PlayerSnapshot::nickname))
                .map(player -> player.nickname() + ':' + player.stack()
                + ':' + player.streetBet() + ':' + player.potContribution()
                + ':' + player.active() + ':' + player.spectator() + ':'
                + player.exited() + ':' + player.position() + ':'
                + player.decision() + ':' + player.actionKind() + ':'
                + player.holeCards().stream().map(card -> card.code() + '/'
                + card.visible() + '/' + card.faceUp()).collect(
                        java.util.stream.Collectors.joining(",")))
                .collect(java.util.stream.Collectors.joining(";"));
        String canonical = snapshot.street() + "|" + snapshot.pot() + "|"
                + snapshot.currentTurnNickname() + "|" + snapshot.paused()
                + "|" + snapshot.presentation().potPrefix() + "|" + cards
                + "|" + players;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    String firstHotJoinPublicFingerprintDiagnostic() {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null) return "missing";
        String cards = snapshot.communityCards().stream()
                .map(card -> card.code() + ':' + card.visible() + ':'
                + card.faceUp())
                .collect(java.util.stream.Collectors.joining(","));
        String players = snapshot.players().stream()
                .filter(player -> !player.warming())
                .sorted(java.util.Comparator.comparing(
                        TableSnapshot.PlayerSnapshot::nickname))
                .map(player -> player.nickname() + ':' + player.stack()
                + ':' + player.streetBet() + ':' + player.potContribution()
                + ':' + player.active() + ':' + player.spectator() + ':'
                + player.exited() + ':' + player.position() + ':'
                + player.decision() + ':' + player.actionKind() + ':'
                + player.holeCards().stream().map(card -> card.code() + '/'
                + card.visible() + '/' + card.faceUp()).collect(
                        java.util.stream.Collectors.joining(",")))
                .collect(java.util.stream.Collectors.joining(";"));
        return "street=" + snapshot.street() + " pot=" + snapshot.pot()
                + " turn=" + snapshot.currentTurnNickname()
                + " paused=" + snapshot.paused() + " prefix="
                + snapshot.presentation().potPrefix() + " cards=" + cards
                + " players=" + players;
    }

    String firstHotJoinHandFingerprint() {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null) return "missing";
        String players = snapshot.players().stream()
                .filter(player -> !player.warming())
                .sorted(java.util.Comparator.comparing(
                        TableSnapshot.PlayerSnapshot::nickname))
                .map(player -> player.nickname() + ':' + player.stack()
                + ':' + player.streetBet() + ':' + player.potContribution()
                + ':' + player.active() + ':' + player.spectator() + ':'
                + player.exited() + ':' + player.position() + ':'
                + player.decision() + ':' + player.actionKind() + ':'
                + player.holeCards().stream().map(card -> card.code() + '/'
                + card.visible() + '/' + card.faceUp()).collect(
                        java.util.stream.Collectors.joining(",")))
                .collect(java.util.stream.Collectors.joining(";"));
        String canonical = snapshot.pot() + "|"
                + snapshot.currentTurnNickname() + "|" + snapshot.paused()
                + "|" + snapshot.presentation().potPrefix() + "|" + players;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    String firstHotJoinPublicBoard() {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null) return "missing";
        return snapshot.communityCards().stream()
                .filter(card -> card.visible() && card.faceUp()
                && !card.code().isBlank())
                .map(TableSnapshot.CardSnapshot::code)
                .collect(java.util.stream.Collectors.joining(","));
    }

    boolean hasHotJoinDurableTableStatus() {
        GdxTableViewState projection = state.get();
        if (projection == null || projection.gameConfiguration() == null) {
            return false;
        }
        GameConfigCodecV1.Configuration configuration
                = projection.gameConfiguration();
        return projection.handNumber() > 0
                && MoneyMath.compare(projection.smallBlind(),
                        configuration.smallBlind()) == 0
                && MoneyMath.compare(projection.bigBlind(),
                        configuration.bigBlind()) == 0
                && projection.maximumHands() == configuration.hands()
                && projection.blindIncreaseInterval()
                        == configuration.blindsDouble()
                && projection.blindIncreaseType()
                        == configuration.blindsDoubleType();
    }

    int maximumHands() {
        GdxTableViewState projection = state.get();
        return projection == null ? -1 : projection.maximumHands();
    }

    String communityCardDiagnostic() {
        GdxTableViewState projection = state.get();
        if (projection == null) return "<renderer not opened>";
        return projection.snapshot().communityCards().stream()
                .map(card -> "[" + card.code() + ",visible="
                + card.visible() + ",faceUp=" + card.faceUp() + "]")
                .collect(java.util.stream.Collectors.joining(","));
    }

    boolean localHoleCardsRemainRevealed() {
        GdxTableViewState projection = state.get();
        if (projection == null) return false;
        return projection.snapshot().players().stream()
                .filter(player -> player.nickname().equals(
                        projection.snapshot().localNickname()))
                .findFirst()
                .map(player -> player.holeCards().size() == 2
                        && player.holeCards().stream().allMatch(card
                                -> !card.code().isBlank() && card.faceUp()))
                .orElse(false);
    }

    boolean localCardsArePubliclyHidden() {
        GdxTableViewState projection = state.get();
        if (projection == null) return false;
        return projection.snapshot().players().stream()
                .filter(player -> player.nickname().equals(
                        projection.snapshot().localNickname()))
                .findFirst()
                .map(player -> player.holeCards().stream().allMatch(card
                        -> card.code().isBlank() && !card.faceUp()))
                .orElse(false);
    }

    boolean activeRemoteCardSlotsAreSafeBacks() {
        GdxTableViewState projection = state.get();
        if (projection == null) return false;
        return activeRemoteCardSlotsAreSafeBacks(projection.snapshot())
                && productTable().hasRestingRemoteCardBacks();
    }

    private static boolean activeRemoteCardSlotsAreSafeBacks(
            TableSnapshot snapshot) {
        List<TableSnapshot.PlayerSnapshot> activeRemotes = snapshot.players()
                .stream()
                .filter(player -> !player.nickname().equals(
                        snapshot.localNickname()))
                .filter(player -> player.active() && !player.spectator()
                        && !player.exited()
                        && player.decision() != TableSnapshot.Decision.FOLD)
                .toList();
        return !activeRemotes.isEmpty() && activeRemotes.stream().allMatch(
                player -> player.holeCards().size() == 2
                && player.holeCards().stream().allMatch(
                        card -> card.visible() && !card.faceUp()
                        && card.code().isBlank()));
    }

    String remoteCardSlotDiagnostic() {
        GdxTableViewState projection = state.get();
        if (projection == null) return "<renderer not opened>";
        TableSnapshot snapshot = projection.snapshot();
        return snapshot.players().stream()
                .filter(player -> !player.nickname().equals(
                        snapshot.localNickname()))
                .map(player -> player.nickname()
                + "{active=" + player.active()
                + ",spectator=" + player.spectator()
                + ",warming=" + player.warming()
                + ",exited=" + player.exited()
                + ",cards=" + player.holeCards().stream()
                        .map(card -> "[code="
                        + (card.code().isBlank() ? "_" : card.code())
                        + ",up=" + card.faceUp()
                        + ",visible=" + card.visible() + "]")
                        .collect(java.util.stream.Collectors.joining())
                + "}")
                .collect(java.util.stream.Collectors.joining(", "));
    }

    boolean hasLocalDealAfter(long handId) {
        return localDeals.entrySet().stream().anyMatch(entry
                -> entry.getKey() > handId && entry.getValue().size() == 2);
    }

    String localNickname() {
        GdxTableViewState projection = state.get();
        return projection == null ? "" : projection.snapshot().localNickname();
    }

    List<String> visualSeatOrder() {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return CoronaPokerGdxTable.visualSeatPlayers(projection.snapshot())
                .stream().map(TableSnapshot.PlayerSnapshot::nickname).toList();
    }

    boolean hasImmediateRebuy(String nickname) {
        return immediateRebuys.getOrDefault(nickname, 0d) > 0;
    }

    boolean isPaused() {
        GdxTableViewState projection = state.get();
        return projection != null && projection.snapshot().paused();
    }

    boolean isLastHand() {
        GdxTableViewState projection = state.get();
        return projection != null && projection.lastHand();
    }

    boolean sawPaused() {
        return sawPaused.get();
    }

    boolean resumedAfterPause() {
        return resumedAfterPause.get();
    }

    int completedHands() {
        return endedHands.get();
    }

    TableSessionSummary summary() {
        return summary.get();
    }

    Map<String, Double> balancesByNickname() {
        TableSessionSummary finalSummary = summary.get();
        assertNotNull(finalSummary);
        Map<String, Double> balances = new TreeMap<>();
        finalSummary.balances().forEach(balance -> balances.put(
                balance.nickname(), balance.finalStack()));
        return balances;
    }

    Set<String> activeNicknames() {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(player -> !player.exited())
                .map(TableSnapshot.PlayerSnapshot::nickname)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    Set<String> spectatorNicknames() {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(TableSnapshot.PlayerSnapshot::spectator)
                .map(TableSnapshot.PlayerSnapshot::nickname)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    Set<String> warmingNicknames() {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(TableSnapshot.PlayerSnapshot::warming)
                .map(TableSnapshot.PlayerSnapshot::nickname)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    boolean sawWarmingSeatRoster(String nickname) {
        return observedWarmingSeatRosters.contains(nickname);
    }

    synchronized boolean isCurrentTurnOf(String nickname, long hand) {
        GdxTableViewState projection = state.get();
        return projection != null && currentHand.get() == hand
                && nickname.equals(projection.snapshot().currentTurnNickname());
    }

    boolean hasUsableLatency(String nickname) {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(player -> player.nickname().equals(nickname))
                .anyMatch(player -> CoronaPokerGdxTable
                        .effectiveLatencyMillis(player) >= 0);
    }

    boolean pendingLatencyIndicatorIsRed(String nickname) {
        TableSnapshot.PlayerSnapshot player = playerSnapshot(nickname);
        return CoronaPokerGdxTable.effectiveLatencyMillis(player)
                == LobbyParticipant.NO_LATENCY
                && Color.rgba8888(CoronaPokerGdxTable.latencyColor(player))
                        == 0xf44336ff;
    }

    String latencyDiagnostic(String nickname) {
        TableSnapshot.PlayerSnapshot player = playerSnapshot(nickname);
        return "primary=" + player.latency() + " secondary="
                + player.previousLatency() + " timedOut=" + player.timedOut();
    }

    private TableSnapshot.PlayerSnapshot playerSnapshot(String nickname) {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(player -> player.nickname().equals(nickname))
                .findFirst().orElseThrow();
    }

    boolean firstHotJoinLocalIsWarming() {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null) {
            return false;
        }
        return snapshot.players().stream()
                .filter(player -> player.nickname().equals(
                        snapshot.localNickname()))
                .anyMatch(player -> player.warming()
                        && player.spectator() && !player.exited());
    }

    double stackOf(String nickname) {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(player -> player.nickname().equals(nickname))
                .findFirst().orElseThrow().stack();
    }

    double buyInOf(String nickname) {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(player -> player.nickname().equals(nickname))
                .findFirst().orElseThrow().buyIn();
    }

    int rebuyCountOf(String nickname) {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(player -> player.nickname().equals(nickname))
                .findFirst().orElseThrow().rebuyCount();
    }

    double immediateRebuyAmountOf(String nickname) {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(player -> player.nickname().equals(nickname))
                .findFirst().orElseThrow().presentation()
                .immediateRebuyAmount();
    }

    double effectiveStackOf(String nickname) {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        TableSnapshot.PlayerSnapshot player = projection.snapshot().players()
                .stream()
                .filter(candidate -> candidate.nickname().equals(nickname))
                .findFirst().orElseThrow();
        return player.stack() + player.streetBet();
    }

    Set<String> playingNicknames() {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        return projection.snapshot().players().stream()
                .filter(player -> !player.exited() && !player.spectator())
                .map(TableSnapshot.PlayerSnapshot::nickname)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    String playerStateDiagnostic() {
        GdxTableViewState projection = state.get();
        if (projection == null) {
            return "<renderer not opened>";
        }
        return projection.snapshot().players().stream()
                .map(player -> player.nickname()
                + "{stack=" + player.stack()
                + ",active=" + player.active()
                + ",spectator=" + player.spectator()
                + ",exit=" + player.exited() + "}")
                .collect(java.util.stream.Collectors.joining(", "));
    }

    String configurationDiagnostic() {
        GdxTableViewState projection = state.get();
        if (projection == null || projection.gameConfiguration() == null) {
            return "<no configuration event>";
        }
        return "botRebuy=" + projection.gameConfiguration().botRebuy()
                + ",rebuy=" + projection.gameConfiguration().rebuy()
                + ",hands=" + projection.gameConfiguration().hands();
    }

    boolean sawSpectator(String nickname) {
        return spectatorsEver.contains(nickname);
    }

    boolean sawSpectatorReactivated(String nickname) {
        return reactivatedSpectators.contains(nickname);
    }

    boolean sawDeparture(String nickname) {
        return departures.containsKey(nickname);
    }

    boolean sawReconnectingPlayer(String nickname) {
        return reconnectingPlayersEver.contains(nickname);
    }

    void assertNeverShowedReconnectFor(String nickname) {
        assertFalse(sawReconnectingPlayer(nickname),
                nickname + " was visibly projected as reconnecting");
    }

    void assertNoUnexpectedReconnects(Set<String> allowed) {
        Set<String> unexpected = new java.util.HashSet<>(
                reconnectingPlayersEver);
        unexpected.removeAll(allowed);
        assertTrue(unexpected.isEmpty(),
                "unexpected visible reconnect projection: " + unexpected);
    }

    void assertShowedExpectedReconnects(Set<String> expected) {
        assertTrue(reconnectingPlayersEver.containsAll(expected),
                "missing visible reconnect projection: expected=" + expected
                + ", observed=" + reconnectingPlayersEver);
    }

    String departureLabel(String nickname) {
        return departures.getOrDefault(nickname, "");
    }

    void assertDepartureLabel(String nickname, String expected) {
        assertEquals(expected, departureLabel(nickname),
                "wrong visible departure label for " + nickname);
    }

    long gameProgressSequence() {
        return lastGameProgressSequence.get();
    }

    long currentHand() {
        return currentHand.get();
    }

    private void rememberSpectatorTransitions(TableSnapshot snapshot) {
        for (TableSnapshot.PlayerSnapshot player : snapshot.players()) {
            if (player.spectator()) {
                spectatorsEver.add(player.nickname());
            } else if (!player.exited()
                    && spectatorsEver.contains(player.nickname())) {
                reactivatedSpectators.add(player.nickname());
            }
        }
    }

    private void observeLiveConnectivity(TableSnapshot snapshot) {
        if (closed.get()) return;
        CoronaPokerGdxTable liveTable = productTable.get();
        if (liveTable == null || lobby == null) return;
        snapshot.players().stream()
                .map(TableSnapshot.PlayerSnapshot::nickname)
                .filter(liveTable::isLiveReconnectingPlayer)
                .forEach(reconnectingPlayersEver::add);
    }

    void recordLocalStraddleDecision() {
        localStraddleDecisions.incrementAndGet();
        localStraddleHand.set(currentHand.get());
    }

    void assertStraddleComplete(int expectedHands) {
        assertComplete(expectedHands);
        assertEquals(Set.of(1L, 2L, 3L), straddleHands);
        assertEquals(1, localStraddleDecisions.get(),
                "each human must receive exactly one straddle decision");
        assertEquals(Set.of(1L, 2L, 3L), localDeals.keySet());
        assertTrue(localDeals.values().stream().allMatch(cards
                -> cards.size() == 2));
        long hand = localStraddleHand.get();
        List<TableSnapshot.CardSnapshot> cards = localDeals.get(hand);
        assertNotNull(cards);
        assertTrue(cards.stream().noneMatch(
                TableSnapshot.CardSnapshot::faceUp),
                "straddler cards must stay hidden until the decision");
        Long reveal = localRevealSequences.get(hand);
        Long action = firstActionSequences.get(hand);
        assertNotNull(reveal,
                "accepted straddle must reveal the deferred pocket cards");
        assertNotNull(action,
                "accepted straddle must reach a betting decision");
        assertTrue(action > reveal,
                "betting cannot overtake the accepted straddle reveal");
    }

    private void assertCanonicalPlayerPresentation(TableSnapshot snapshot,
            GdxTableViewState projection, TableVisualEvent currentEvent) {
        for (TableSnapshot.PlayerSnapshot player : snapshot.players()) {
            List<TableSnapshot.CardSnapshot> cards
                    = projection.presentedHoleCards(player.nickname());
            if (player.spectator() && !player.exited()) {
                assertTrue(cards.isEmpty(), player.nickname()
                        + " spectator must not show placeholder cards");
                assertEquals(TableSnapshot.Position.NONE, player.position(),
                        player.nickname()
                        + " passive observer cannot own dealer/blind/straddle");
                assertFalse(player.underTheGun(), player.nickname()
                        + " passive observer cannot own under-the-gun");
                String expectedStatus = presentationText().translate(
                        player.warming() ? "game.calentando"
                                : "player.espectador").toUpperCase(
                                        java.util.Locale.ROOT);
                assertEquals(expectedStatus,
                        CoronaPokerGdxTable.spectatorStatusLabel(player,
                                presentationText()),
                        player.nickname()
                        + " must keep its canonical spectator role label");
            } else if (reactivatedSpectators.contains(player.nickname())) {
                assertTrue(cards.stream().noneMatch(
                        card -> "joker".equals(card.code())),
                        player.nickname()
                        + " restored obsolete spectator placeholders");
            }
            if (!player.spectator() && !player.exited()) {
                TableVisualEvent.PlayerAction.ActionKind projectedAction
                        = projection.actionKind(player.nickname());
                if (player.actionKind() != TableSnapshot.ActionKind.NONE) {
                    assertEquals(player.actionKind().name(),
                            projectedAction == null ? null
                                    : projectedAction.name(),
                            player.nickname()
                            + " lost its canonical action semantics");
                    if (!player.presentation().publicActionLabel().isBlank()) {
                        assertEquals(player.presentation().publicActionLabel(),
                                projection.actionLabel(player.nickname()),
                                player.nickname()
                                + " lost its canonical action caption");
                        if (player.actionKind()
                                == TableSnapshot.ActionKind.CALL) {
                            assertEquals(presentationText().translate(
                                    "action.label.call2"),
                                    player.presentation().publicActionLabel(),
                                    player.nickname()
                                    + " exposed an amount in VA/CALL");
                        }
                    }
                }
                if (player.decision() == TableSnapshot.Decision.FOLD) {
                    if (currentEvent instanceof TableVisualEvent.PlayerAction action
                            && action.nickname().equals(player.nickname())
                            && action.kind()
                            == TableVisualEvent.PlayerAction.ActionKind.FOLD) {
                        // PlayerAction records the accepted fold first; the
                        // immediately following FoldHoleCards event owns the
                        // visual removal/dimming animation.
                        continue;
                    }
                    assertTrue(projection.foldedThisHand(player.nickname()),
                            player.nickname()
                            + " lost its canonical folded presentation");
                    assertTrue(CoronaPokerGdxTable.shouldDimSeat(
                            player.active(),
                            projection.hasHandResult(player.nickname()),
                            projection.foldedThisHand(player.nickname())),
                            player.nickname()
                            + " folded seat is not visually dimmed");
                    if (!player.nickname().equals(snapshot.localNickname())) {
                        assertTrue(cards.isEmpty(), player.nickname()
                                + " kept remote pocket cards after folding");
                    }
                } else if (player.decision()
                        == TableSnapshot.Decision.ALL_IN) {
                    assertEquals(
                            TableVisualEvent.PlayerAction.ActionKind.ALL_IN,
                            projectedAction, player.nickname()
                            + " lost its persistent ALL IN presentation");
                }
            }
            TableSnapshot.PlayerPresentation presentation
                    = player.presentation();
            TableVisualEvent.RebuyDecision.Phase expectedRebuy
                    = presentation.rebuyPhase()
                            == TableSnapshot.RebuyPhase.NONE
                                    ? null
                                    : TableVisualEvent.RebuyDecision.Phase
                                            .valueOf(presentation
                                                    .rebuyPhase().name());
            assertEquals(expectedRebuy,
                    projection.rebuyDecision(player.nickname()),
                    player.nickname()
                    + " changed its canonical rebuy presentation");
            assertEquals(presentation.immediateRebuyAmount(),
                    projection.immediateRebuyAmount(player.nickname()),
                    player.nickname()
                    + " changed its canonical immediate-rebuy amount");
            if (presentation.showingCards() && !player.spectator()) {
                // A busted player can become ESPECTADOR while the canonical
                // previous-hand verdict remains available for audit/rebuy
                // state. The spectator role deliberately suppresses that
                // pocket in the renderer, so it must not also be required as
                // a visible showdown hand here.
                assertEquals(2, cards.size(), player.nickname()
                        + " lost its public showdown cards");
                assertTrue(cards.stream().allMatch(card -> card.visible()
                        && card.faceUp() && !card.code().isBlank()),
                        player.nickname()
                        + " public showdown cards are not face up");
            }
            if (presentation.partialHand()) {
                assertEquals(presentation.partialWinPercentage(),
                        projection.partialHandPercentage(player.nickname()),
                        player.nickname()
                        + " lost its Monte Carlo presentation");
                assertFalse(projection.hasHandResult(player.nickname()),
                        player.nickname()
                        + " rendered a partial hand as a final result");
            }
            if (presentation.resultResolved()) {
                assertTrue(projection.hasHandResult(player.nickname()),
                        player.nickname()
                        + " lost its final showdown result after "
                        + (currentEvent == null ? "INITIAL_STATE"
                                : currentEvent.getClass().getSimpleName()));
                assertEquals(presentation.publicHandName(),
                        projection.resolvedHandName(player.nickname()),
                        player.nickname()
                        + " changed its public hand name");
                assertEquals(player.winner(),
                        projection.resolvedHandWinner(player.nickname()),
                        player.nickname()
                        + " changed its winner semantics");
                assertEquals(presentation.wonPotIndexes(),
                        projection.resolvedWonPotIndexes(player.nickname()),
                        player.nickname()
                        + " lost its won-pot indexes");
            }
            assertEquals(presentation.returnedSidePot(),
                    projection.returnedSidePot(player.nickname()),
                    player.nickname()
                    + " changed its returned-side-pot semantics");
            if (presentation.showdownHighlightEnabled()) {
                GdxTableViewState.ShowdownHighlightState highlight
                        = projection.showdownHighlight(player.nickname());
                assertNotNull(highlight, player.nickname()
                        + " lost its showdown highlight");
                assertEquals(presentation.winningHoleCardSlots(),
                        highlight.holeCardSlots(), player.nickname()
                        + " changed highlighted hole cards");
                assertEquals(presentation.winningCommunityCardSlots(),
                        highlight.communityCardSlots(), player.nickname()
                        + " changed highlighted community cards");
            } else {
                GdxTableViewState.ShowdownHighlightState highlight
                        = projection.showdownHighlight(player.nickname());
                if (highlight != null) {
                    assertTrue(rabbitHighlightNicknames.contains(
                            player.nickname()), player.nickname()
                            + " invented a showdown highlight");
                }
            }
            if (player.nickname().equals(snapshot.localNickname())) {
                boolean folded = projection.foldedThisHand(player.nickname());
                boolean allIn = projection.actionKind(player.nickname())
                        == TableVisualEvent.PlayerAction.ActionKind.ALL_IN;
                boolean settled = projection.hasHandResult(player.nickname());
                boolean localTurn = player.nickname().equals(
                        snapshot.currentTurnNickname());
                String status = CoronaPokerGdxTable.localHudTurnStatus(
                        localTurn, settled, folded, allIn,
                        player, presentationText());
                String waiting = presentationText().translate(
                        "gdx.table.hud.waiting_turn");
                if (player.spectator()) {
                    assertFalse(waiting.equalsIgnoreCase(status),
                            "a local spectator cannot be waiting for a turn");
                    assertFalse(status.isBlank(),
                            "a local spectator needs a canonical status");
                    if (player.warming()) {
                        assertEquals(presentationText().translate(
                                "game.calentando").toUpperCase(
                                        java.util.Locale.ROOT), status,
                                "a warming local seat must say CALENTANDO");
                        assertEquals(status,
                                CoronaPokerGdxTable.localHudIdleMessage(false,
                                        false, true, true,
                                        presentationText()),
                                "the full and compact local HUD must agree on CALENTANDO");
                    }
                } else if (settled || folded || allIn || player.exited()
                        || !player.active()) {
                    assertTrue(status.isBlank(),
                            "a non-actionable local player cannot advertise a turn state");
                } else {
                    String expected = presentationText().translate(localTurn
                            ? "action.hablas_tu"
                            : "gdx.table.hud.waiting_turn");
                    assertTrue(expected.equalsIgnoreCase(status),
                            "an actionable local player needs the matching turn state");
                }
            }
        }
    }

    boolean sawBootstrappedFoldedSeat() {
        return sawBootstrappedFoldedSeat.get();
    }

    boolean firstHotJoinHasAllInPresentation() {
        return hasPublicAllInPresentation(firstHotJoinState.get());
    }

    private static boolean hasPublicAllInPresentation(TableSnapshot snapshot) {
        if (snapshot == null || !snapshot.currentTurnNickname().isBlank()) {
            return false;
        }
        long publicReveals = snapshot.players().stream()
                .filter(player -> !player.spectator() && !player.exited())
                .filter(player -> player.presentation().showingCards())
                .filter(player -> player.holeCards().size() == 2)
                .filter(player -> player.holeCards().stream().allMatch(card
                        -> card.visible() && card.faceUp()
                        && !card.code().isBlank()))
                .count();
        boolean exactAllIn = snapshot.players().stream()
                .filter(player -> !player.spectator() && !player.exited())
                .anyMatch(player -> player.decision()
                        == TableSnapshot.Decision.ALL_IN
                        && player.actionKind()
                        == TableSnapshot.ActionKind.ALL_IN);
        boolean publicOutcome = snapshot.players().stream()
                .anyMatch(player -> player.presentation().partialHand());
        publicOutcome = publicOutcome || snapshot.players().stream()
                .anyMatch(player -> player.presentation().resultResolved());
        return publicReveals >= 2 && exactAllIn && publicOutcome;
    }

    boolean firstHotJoinHasRunItTwicePresentation() {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null || !snapshot.currentTurnNickname().isBlank()
                || snapshot.pot() <= 0d) {
            return false;
        }
        long publicReveals = snapshot.players().stream()
                .filter(player -> !player.spectator() && !player.exited())
                .filter(player -> player.presentation().showingCards())
                .filter(player -> player.holeCards().size() == 2)
                .filter(player -> player.holeCards().stream().allMatch(card
                        -> card.visible() && card.faceUp()
                        && !card.code().isBlank()))
                .count();
        boolean exactAllIn = snapshot.players().stream()
                .filter(player -> !player.spectator() && !player.exited())
                .anyMatch(player -> player.decision()
                        == TableSnapshot.Decision.ALL_IN
                        && player.actionKind()
                        == TableSnapshot.ActionKind.ALL_IN);
        String sideA = presentationText().translate(
                "runittwice.pot_label_a");
        String expected = presentationText().translate(
                "runittwice.pot_label_full", sideA);
        return publicReveals >= 2 && exactAllIn
                && expected.equals(snapshot.presentation().potPrefix());
    }

    private void seedRunItTwiceBoardFromHotJoin(
            TableVisualEvent.HotJoinState hotJoinState) {
        TableSnapshot snapshot = hotJoinState.snapshot();
        String sideA = presentationText().translate(
                "runittwice.pot_label_a");
        String expected = presentationText().translate(
                "runittwice.pot_label_full", sideA);
        if (snapshot.pot() <= 0d
                || !expected.equals(snapshot.presentation().potPrefix())) {
            return;
        }
        runItTwiceSideASequence.compareAndSet(0L, hotJoinState.sequence());
        runItTwiceSideAPot.compareAndSet(null, snapshot.pot());
        runItTwiceSideAPrefix.compareAndSet(null,
                snapshot.presentation().potPrefix());
    }

    boolean sawHotJoinPartialHand() {
        return sawHotJoinPartialHand.get();
    }

    boolean firstHotJoinHasShowdownPresentation() {
        TableSnapshot snapshot = firstHotJoinState.get();
        if (snapshot == null
                || snapshot.street() != TableSnapshot.Street.SHOWDOWN
                || !snapshot.currentTurnNickname().isBlank()) {
            return false;
        }
        long publicReveals = snapshot.players().stream()
                .filter(player -> !player.spectator() && !player.exited())
                .filter(player -> player.presentation().showingCards())
                .filter(player -> player.holeCards().size() == 2)
                .filter(player -> player.holeCards().stream().allMatch(card
                        -> card.visible() && card.faceUp()
                        && !card.code().isBlank()))
                .count();
        boolean publicResult = snapshot.players().stream()
                .filter(player -> !player.spectator() && !player.exited())
                .anyMatch(player -> player.presentation().resultResolved()
                        || !player.presentation().publicHandName().isBlank());
        return publicReveals >= 2 && publicResult;
    }

    boolean sawHotJoinSettlement() {
        return sawHotJoinSettlement.get();
    }

    private void assertWarmingContinuity(TableSnapshot snapshot,
            TableVisualEvent event) {
        Map<String, TableSnapshot.PlayerSnapshot> players = snapshot.players()
                .stream().collect(java.util.stream.Collectors.toMap(
                        TableSnapshot.PlayerSnapshot::nickname,
                        java.util.function.Function.identity()));
        for (String nickname : Set.copyOf(warmingAwaitingAdmission)) {
            TableSnapshot.PlayerSnapshot player = players.get(nickname);
            if (player == null || player.exited() || !player.spectator()) {
                warmingAwaitingAdmission.remove(nickname);
                continue;
            }
            if (!player.warming()
                    && MoneyMath.compare(player.stack(), 0d) == 0) {
                assertTrue(event instanceof TableVisualEvent.SeatRoster,
                        nickname + " left CALENTANDO outside a roster boundary");
                assertTrue(currentHand.get() > 0L
                                && endedHandIds.contains(currentHand.get()),
                        nickname + " left CALENTANDO before the current hand ended");
                warmingAwaitingAdmission.remove(nickname);
                continue;
            }
            assertTrue(player.warming(), nickname
                    + " changed from CALENTANDO to ESPECTADOR before admission");
        }
        snapshot.players().stream()
                .filter(TableSnapshot.PlayerSnapshot::warming)
                .map(TableSnapshot.PlayerSnapshot::nickname)
                .forEach(nickname -> {
                    warmingAwaitingAdmission.add(nickname);
                    if (event instanceof TableVisualEvent.SeatRoster) {
                        observedWarmingSeatRosters.add(nickname);
                    }
                });
    }

    synchronized void assertTerminalRabbitComplete(boolean host) {
        assertEquals(Set.of(1L), preparedHandIds);
        assertEquals(Set.of(1L), endedHandIds);
        assertEquals(TableSessionSummary.CloseReason.COMPLETED, summary().reason());
        assertEquals(1, summary().handCount());
        assertTrue(sawPlayerAction("server", TableVisualEvent.PlayerAction.ActionKind.FOLD),
                "the final hand must end by fold with Rabbit slots");
        assertEquals(2, terminalRabbitResults.size());
        if (host) assertTrue(terminalRabbitRevealed, "the Rabbit cards were not revealed");

        long stackBeforePaidRabbit = Math.round(terminalRabbitResults.get(0).stackAfter() * 100d);
        long debitedStack = Math.round(terminalRabbitResults.get(1).stackAfter() * 100d);
        assertEquals(stackBeforePaidRabbit - 10L, debitedStack);
        Map<String, Double> finalBalances = balancesByNickname();
        assertEquals(Set.of("server", "client1"), finalBalances.keySet());
        assertEquals(debitedStack, Math.round(finalBalances.get("server") * 100d));
        long buyins = summary().balances().stream()
                .mapToLong(balance -> Math.round(balance.totalBuyin() * 100d)).sum();
        assertEquals(buyins - stackBeforePaidRabbit + 10L,
                Math.round(finalBalances.get("client1") * 100d),
                "the fold winner must receive the entire remainder including the Rabbit fee");
    }

    void assertComplete(int expectedHands) {
        assertCompleteState(expectedHands, expectedPlayers, null,
                expectedPlayers, true);
    }

    void assertCompleteWithHistoricalBalances(int expectedHands,
            int expectedActivePlayers, int expectedBalanceRows) {
        assertCompleteState(expectedHands, null, expectedActivePlayers,
                expectedBalanceRows, true);
    }

    void assertCompleteWithHistoricalBalances(int expectedHands,
            int expectedBalanceRows) {
        assertCompleteState(expectedHands, null, null,
                expectedBalanceRows, true);
    }

    void assertHandStartedWithPlayers(long handId, Set<String> expected) {
        assertEquals(expected, playersAtHandStart.get(handId),
                "unexpected active roster at start of hand " + handId);
    }

    void assertCompleteAsPassiveObserver(int expectedHands,
            int expectedSnapshotPlayers, int expectedBalanceRows) {
        // A passive observer may receive a peer's terminal EXIT while the
        // independent JVMs are closing after the final summary.  The roster
        // must still be complete, but requiring every row to remain non-exited
        // at that instant makes process teardown order part of the game oracle.
        // Assert the authoritative visible roster and durable balances instead.
        assertCompleteState(expectedHands, expectedSnapshotPlayers, null,
                expectedBalanceRows, false);
    }

    private void assertCompleteState(int expectedHands,
            Integer expectedSnapshotPlayers, Integer expectedActivePlayers,
            int expectedBalanceRows, boolean requireLocalControls) {
        GdxTableViewState projection = state.get();
        assertNotNull(projection);
        assertEquals(expectedHands, endedHands.get());
        assertEquals(expectedHands, endedHandIds.size(),
                "completed-hand count must represent distinct hands");
        Set<Long> closedHandIds = new HashSet<>(endedHandIds);
        closedHandIds.addAll(skippedRecoveredHandIds);
        assertEquals(preparedHandIds, closedHandIds,
                "a completed table cannot leave a prepared hand open");
        if (requireLocalControls) {
            assertTrue(sawLocalControls.get(), () -> localNickname()
                    + " never received enabled local action controls; trace="
                    + actionTrace);
        }
        assertTrue(checkedActionLabels.get() > 0,
                "completed GDX scenario never checked an action label");
        assertTrue(checkedTableInfoLabels.get() > 0,
                "completed GDX scenario never checked blinds/hand labels");
        assertTrue(checkedPotLabels.get() > 0,
                "completed GDX scenario never checked the pot label");
        assertTrue(checkedResultLabels.get() > 0,
                "completed GDX scenario never checked showdown result labels");
        assertTrue(sawRemoteAction.get(), () -> localNickname()
                + " never observed a remote action; trace=" + actionTrace);
        assertTrue(streets.containsAll(EnumSet.of(
                TableSnapshot.Street.PREFLOP,
                TableSnapshot.Street.FLOP,
                TableSnapshot.Street.TURN,
                TableSnapshot.Street.RIVER,
                TableSnapshot.Street.SHOWDOWN)));
        if (expectedSnapshotPlayers != null) {
            assertEquals(expectedSnapshotPlayers,
                    projection.snapshot().players().size(),
                    this::playerStateDiagnostic);
        }
        if (expectedActivePlayers != null) {
            assertEquals(expectedActivePlayers, activeNicknames().size(),
                    this::playerStateDiagnostic);
        }
        assertEquals(5, projection.snapshot().communityCards().size());
        assertTrue(projection.snapshot().communityCards().stream()
                .allMatch(card -> card.visible() && card.faceUp()));
        TableSessionSummary finalSummary = summary.get();
        assertNotNull(finalSummary);
        assertEquals(TableSessionSummary.CloseReason.COMPLETED,
                finalSummary.reason());
        assertEquals(table.initialState().localNickname(),
                finalSummary.localNickname());
        assertEquals(expectedBalanceRows, finalSummary.balances().size());
        double stacks = finalSummary.balances().stream()
                .mapToDouble(TableSessionSummary.PlayerBalance::finalStack)
                .sum();
        double buyins = finalSummary.balances().stream()
                .mapToDouble(TableSessionSummary.PlayerBalance::totalBuyin)
                .sum();
        assertEquals(buyins, stacks, 0.001d);
    }

    @Override
    public void close() {
        AutoCloseable subscription = lobbySubscription.getAndSet(null);
        if (subscription != null) {
            try {
                subscription.close();
            } catch (Exception failure) {
                throw new AssertionError(
                        "could not detach scenario lobby observer", failure);
            }
        }
    }
}
