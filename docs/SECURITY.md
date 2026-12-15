<div align="justify">

# Security architecture

How CoronaPoker detects or prevents cheating by untrusted hosts and peers, within the explicit limits in §9. This document covers the cryptographic primitives, the data flows that bind them together, and the failure modes they detect. The deeper internal spec for the identity layer lives in [`ec-identity-spec.md`](ec-identity-spec.md).

---

## Diagrams

Three reference diagrams give the whole picture at a glance.

### Component architecture

The layers of the crypto subsystem and how they depend on one another, namely the verifiable-deal stack (orchestration down to edwards25519 arithmetic) plus the cross-cutting secure-channel and Ed25519 identity infrastructure.

![CoronaPoker cryptography subsystem architecture](diagrams/crypto-architecture.png)

### Per-hand protocol sequence

Example hand with a playing host and two human clients. It follows the handshake, seat draw, shuffle and rotation, pocket dealing, four betting rounds, three community reveals, showdown and settlement receipts. Sections 2.7 and 7 cover the optional blind straddle and recovery paths.

[![CoronaPoker per-hand cryptographic protocol sequence](diagrams/crypto-hand-sequence.png)](diagrams/crypto-hand-sequence.png)

[Download the full-resolution PNG](diagrams/crypto-hand-sequence.png?raw=1) or open the [editable Draw.io source](diagrams/crypto-hand-sequence.drawio).

### Denial-of-service resistance and the reaction ladder

The availability side of the same threat model, covered in detail in §8. The three layers that stop an authenticated peer from exhausting or freezing the table, the six-tier reaction ladder from SILENT-REFUSE to HARD-LOCKDOWN, and the pause-aware progress deadline that turns a withheld message into an AUTO-EXPEL instead of a permanent freeze.

![CoronaPoker denial-of-service resistance and the section 8 reaction ladder](diagrams/dos-resistance.png)

---

## 1. Threat model

### What the host can see

**Hosting a game does not give a player a readable copy of the shuffled deck.** In a live hand between human players, the host coordinates the exchange of locked cards. The other players check requests on their own machines, even when the host also plays.

| During the hand | What the host receives | What remains private |
|---|---|---|
| Dealing another human player's hole cards | Two cards still locked by the recipient | The recipient applies the last unlock locally. Their client refuses requests to remove that lock on the host's behalf. |
| Opening the flop | Contributions for the three flop positions | The turn and river stay locked. Each client checks the requested positions against its own betting state. |
| Opening the turn | Contributions for the turn position | The river stays locked until its own street. |
| Contested showdown | Signed openings from the contenders | Cards that a player folded without revealing remain private. A losing hand that reached showdown may be verifiable even when the interface hides it. |

The table authorizes a reveal through its **betting state**. A computer may learn a card before its animation finishes. The contributions that open the flop leave the turn and river locked. The host can interrupt a hand. The [response rules](#8-reacting-to-a-cryptographic--security-failure) distinguish a rejected message, a void hand and a blocked settlement.

The recipient must keep control of their computer and private keys. Future streets remain locked to the host while at least one independent participant retains the required community key and enforces the street checks. [Bots, voluntary reveals, departures and showdown](#what-other-participants-and-services-can-see) change which keys are available. The [shuffle analysis](#scope-of-the-shuffle-analysis) explains the mathematical assumptions behind the deck checks.

### Identity and other threats

**Before playing.** Share a table password through a trusted channel. Compare the identity fingerprint with the player over a separate channel when you first meet or when their key changes. A player who moves to another computer can legitimately have a new key. The game records that change and clears the previous verification (§4.3).

The table lists the checks that apply to each situation. Their guarantees depend on the authentication, local integrity and proof assumptions in the [CoronaPoker paper](https://doi.org/10.5281/zenodo.24279299), especially §§3 and 7.

| Adversary | Defended? | How |
|---|---|---|
| Host trying to read a human opponent's private cards during betting | Recipient retains the last lock | Chained DLEQ checks bind private unlock requests to the installed deck and announced keys. Each peer also checks phase and position before contributing (§§2.5 and 2.6) |
| Host trying to see community cards early | Independent street checks | Each peer checks the community rotation and the unlock chain against its installed deck. Its local betting state gates which community positions it will open (§§2.5, 2.6 and 8) |
| Hostile UTG (or a host seated at the UTG) reading its own pocket before it commits the voluntary straddle | Yes | The straddle is a **commit-reveal**: the UTG's pocket unlock is deferred until it broadcasts a signed decision, and every peer refuses to serve that unlock under the normal pocket phase (§2.7) |
| Hostile host posting or skipping a peer's straddle against its signed choice | Yes | In a fresh hand the straddle amount every peer applies comes from the straddler's own **signed** decision (the `STRADDLE` context of §5), so all honest peers converge on the value the straddler committed and no host can override a straddler's signed choice (§2.7) |
| Hostile host hand-picking the seating, and with it the first dealer and blinds | Yes for a completed draw | The seat draw is a **commit-reveal** beacon: every human peer, the host included, contributes a committed secret before any is revealed, and each peer derives the same completed seating from the combined reveals. A host can still abort and restart a draw it dislikes (§2.8, §9) |
| Hostile host presenting a deck with altered card placement | Deck checks | Every peer verifies the shuffle and rotation arguments against its installed deck and expected keys before serving unlocks (§2.6). The de-lock chain separately checks each request (§2.5) |
| Hostile host or peer rewriting hand history | Yes | Per-action Ed25519 signatures + `H_t` ratchet committed by every peer in a signed receipt. The receiver also **binds each signed record to the action it actually played** (type, amount, player id, hand id), so a peer cannot sign one thing and play another (§5.1) |
| Hostile host or peer reporting a false pot payout | Yes | Every peer recomputes and conserves the settlement independently and binds it into `H_final`. A divergent receipt automatically prevents durable close, reset and advancement (§5.4, §6) |
| Hostile host fabricating a paid Rabbit request for another player | Yes | Every `RABBIT_REQ` carries the requester's Ed25519 signature over the hand id, nick and nonce. That proof is preserved inside `RABBIT_AUTH` and reverified by every peer before any fee is applied |
| Network MITM on the ECDH handshake | Yes (with password) | HMAC-SHA512 binding of the shared secret to a table password. Session-key identicon for OOB compare (waiting room, right-click the participant list) |
| Modified or repeated game commands | Channel and application checks | The channel authenticates the IV and ciphertext with HMAC-SHA256. An identical frame still has a valid MAC. The hand-state chain checks action order (§5.2), and CONF handling deduplicates command IDs. |
| Java deserialization gadgets via RECOVERDATA | Yes | Strict `ObjectInputFilter` whitelist (HashMap / String / numeric boxes only, 10 MB cap, depth 20) |
| Off-curve / weak-point attacks on the SRA cascade | Yes | Ristretto255 canonical-encoding validation on every received point (prime-order group ⇒ no small-order / non-canonical ambiguities), atomic security lockdown on failure |
| Card substitution at showdown | Yes | Pocket key reveals signed under a domain-separated context. Mismatch aborts the hand |
| Cross-recipient board fork (host announces different community cards to different peers) | Yes | Host signs community-card announcements. Signature absorbed into every recipient's `H_t` |
| Authenticated peer sending excessive traffic | Resource limits and host controls | Frame size, codec and queue limits bound processing. A monitor warns the host of sustained excess. The host can remove the peer and block its IP for the rest of the lobby (§8.4). |
| Authenticated peer answering PING but withholding a security-critical message the table needs, to freeze it | Yes | The enumerated host-side security-critical waits have generous, pause-aware progress deadlines. On expiry the peer is AUTO-EXPELLED (or the hand MISDEALS) through a deterministic transition (§8.4) |
| Authenticated peer submitting a deal-construction or unlock response in another peer's name | Yes | The table dispatcher binds the claimed nickname to the authenticated sender before queuing the response (§8.4) |
| Local trojan / Ring-0 attacker on the victim's machine | No | Identity keys live in `~/.coronapoker/identity_<player_id>.ed25519` with restricted ACLs. A sufficiently privileged local attacker reads them |
| Collusion of N-1 peers against 1 victim | Inherent | Divergent/missing receipts automatically block durable close, but colluders can still deny service or present one consistent dishonest view |

---

## 2. Mental Poker: SRA cascade

The participants shuffle and lock the deck **collectively**. Each uses separate keys for private and community cards, so opening the board leaves the players' hole cards locked. The [shuffle analysis](#scope-of-the-shuffle-analysis) covers reconstruction, randomness and the scope of the proofs.

### 2.1 Genesis deck

The 52 cards are mapped deterministically to **Ristretto255** group elements:

- For each card index `i` a 64-byte seed is computed as `SHA-512(UTF-8(CARD_LABEL_PREFIX || i))`, where `CARD_LABEL_PREFIX` is the string `"CORONAPOKER_RISTRETTO_CARD_"` and `i` is concatenated as its **decimal ASCII** text (Java string concatenation, `"CORONAPOKER_RISTRETTO_CARD_" + i`, then UTF-8 encoded), not a raw byte index (`getGenesisDeck` in [`RistrettoSRA.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/RistrettoSRA.java)).
- The seed is mapped into the group with the RFC 9496 hash-to-group map (Elligator 2), producing a canonical 32-byte Ristretto encoding (`getGenesisDeck` in [`RistrettoSRA.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/RistrettoSRA.java), `hashToGroupEncoded` in [`Ristretto255.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/Ristretto255.java)).
- Ristretto255 is a **prime-order** group over edwards25519: there is no cofactor to clear and every element has a single canonical encoding, so the off-curve / small-order / non-canonical-encoding ambiguities of the old x-only Curve25519 representation simply do not exist.
- The 52 encodings are the genesis deck. Every peer derives the same deck independently, so nothing has to be sent.

> **Engine.** The pure-Java SRA engine lives under [`crypto/`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/) (`Fe25519`, `Scalar25519`, `EdwardsPoint`, `Ristretto255`, `RistrettoSRA`, `Dleq`), anchored to the RFC 9496 test vectors. Hot field operations use canonical 5×51-bit limbs and protocol scalar ladders use a fixed-width representation. `BigInteger` remains at API boundaries and for uncommon generic operations. These are internal arithmetic backends: canonical encodings, transcripts, proofs and wire formats are unchanged. The Mental-Poker group is **Ristretto255**. The transport handshake uses the JCA `EC` provider's 256-bit key parameters and `ECDH` key agreement (§3).

### 2.2 Lock-permute-rotate

Each peer holds two ephemeral scalars per hand: a **pocket** scalar `k_pocket` and a **community** scalar `k_community`. The cascade walks around the ring:

1. **Pocket lock pass.** Player 1 multiplies every card by their `k_pocket`, permutes the deck with a deterministic AES-256-CTR shuffle (see §2.4), and forwards. Player 2 does the same on top of player 1's output. By the time the deck returns to the dealer, every card has been locked once per ring member with their `k_pocket`, in a permutation nobody fully knows. This is the **pre-rotation** deck.
2. **Community rotation pass.** A separate pass walks the community-card slots and *rotates* each peer's lock: every peer strips its own `k_pocket` from the slot and re-locks it under its `k_community`. Pocket cards keep the full `k_pocket` chain untouched. Community cards end up locked **only** under each peer's `k_community` (the pocket locks are gone). After this rotation, the pocket region remains under the full `k_pocket` chain and the community region is under `k_community`. This is the `MEGAPACKET`, the deck committed in `H_0` (§2.6, §5.2). The rotation is **single-use per cascade** (anti-replay): a second rotation request without a fresh cascade is refused, since serving it would turn the rotation into a covert pocket-unlock oracle (§2.5, §8). The `DECK_ROTATION_REQ` handler and rotation scalars live in [`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java).
3. **Pocket dealing.** Each contributor removes its lock using a DLEQ proof linked to the committed `MEGAPACKET` position. The recipient opens the remaining private lock locally. Section 2.5 describes how the chain ties each step to the agreed deck.
4. **Community reveal per street.** Each peer checks the unlock chain and the street permitted by its own betting state. GATE 6 adds a check on the result of a community unlock (§2.5). The host collects the contributions and signs the community announcement. Each peer incorporates it into `H_t` (§5).

The protocol assigns separate keys to pocket cards and community cards. Each unlock uses the commitment for its region of the deck.

### 2.3 Showdown reveal

At a contested showdown, each remote contender answers `REQ_SHOWDOWN_KEY` with a `RESP_SHOWDOWN_KEY` sent to the host. It contains the private-card **unlock scalar** `u_pocket = k_pocket^-1` and a 64-byte Ed25519 signature. Here `k_pocket` is the lock scalar from §2.2. Publishing its inverse lets anyone with the corresponding locked cards open them. The separate community key is unaffected.

The signature uses the `"SHOWDOWN\0"` domain and covers `HAND_ID || nick || u_pocket || minCard || maxCard`, with two distinct one-byte card indices in ascending order. The signed hand ID comes from local state. The host verifies the replies and broadcasts the cards, unlock scalars and signatures together in `POTCARDS`. Each peer performs these checks.

- Validates the signature against the revealer's pinned Ed25519 pubkey.
- Applies `u_pocket` to the single-locked residual it received earlier during dealing (the `POCKET_CARDS` phase of `CARD_DELIVERY_V1`, held as `single_locked_pocket_cards[nick]`).
- Decodes the resulting curve point to a card index with `RistrettoSRA.resolveCardIndex` against the genesis deck.
- Cross-checks the result against the plaintext the host announced in `POTCARDS`.

The host runs this same check on each `RESP_SHOWDOWN_KEY` before it will include a revealer in `POTCARDS` (`verifyAndStoreShowdownKey`).

The host rejects an invalid remote key reply and closes its authenticated source connection. A client that fails to verify the host’s showdown announcement takes the security-failure path in §8 before payout.

### 2.4 Deterministic shuffle

The permutation each peer applies is generated with **AES-256-CTR** seeded by a per-hand key, then converted to a Fisher-Yates shuffle using **rejection sampling** to eliminate modulo bias ([`DeterministicShuffle.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/DeterministicShuffle.java), `shuffleDeck`, with the unbiased index draw in `DeterministicStream.getUnbiasedInt`). The seed is fresh per hand, so reordering carries no information across hands.

<a id="25-verifiable-dealing-closing-the-blinded-decryption-oracle"></a>

### 2.5 Verifiable dealing and DLEQ proofs

Each hand has separate pocket and community locks. For a lock scalar `k` the participant publishes `K = k * B`. The commitments travel in the `MEGAPACKET` and enter `H_0` (§5.2).

To remove a lock, a participant supplies a new point and a Chaum-Pedersen proof of equality of discrete logarithms (DLEQ). The verifier checks that the same scalar relates `B` to `K` and the point **after** the unlock to the point **before** it. This lets a peer verify a contribution without learning the scalar. See [`Dleq.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/Dleq.java) and [`VerifiableUnlock.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/VerifiableUnlock.java).

The starting point matters. Checking the form of a result alone would leave its origin unverified. [`DealChain.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/DealChain.java) anchors the chain to the locally installed deck position and checks every link against a committed key.

On receipt, the host checks the reply structure, requested slots, existing chain prefixes, and the expected contributor. Before delivering each card, the host verifies the complete chain from the committed deck point. This includes checking every DLEQ proof against its announced key and requiring exactly the expected contributors in the installed hand ring. A peer also verifies the prefix when it extends a chain.

For one per-hand lock scalar, `VerifiableUnlock.KeyContext` derives `k`, `k^-1` and `K = k * B` once and reuses those immutable values across that key's card unlocks. A chain verification decodes and checks each residual once and uses the decoded point for its adjacent proofs. Every verification starts at its committed anchor, and each extension uses a fresh DLEQ nonce.

The chain accepts each contributor at most once and requires canonical, nonidentity points. Before delivering a residue, the host checks that the chain removes every lock in the hand ring except the recipient's. This also applies to the blind straddler's deferred pocket and to community cards after recovery.

The `REQ_SRA_UNLOCK_CHAIN` and `RESP_SRA_UNLOCK_CHAIN` messages carry the chain. Local rules also constrain which contributions a peer will make.

- **Pocket positions.** A peer looks up the requested position in its own `MEGAPACKET` and refuses to strip the lock from either of its own pocket positions.
- **Community cards.** The street check limits the positions eligible for release. As an additional safeguard, GATE 6 rejects a community contribution that would return a recognizable genesis card where another lock should still remain.

The following checks cover how those points were constructed.

### 2.6 Verifiable shuffle and key binding

Each peer independently verifies the bundle for its installed deck. The bundle covers the shuffle transitions, the in-place community rotations and the relation between each transition and the expected keys.

- **Cascade (genesis → pre-rotation).** The shuffle argument adapts a committed product check from Bayer-Groth to a common SRA scalar. The prover commits to permuted challenge weights and publishes the weighted output point `Q`. One Chaum-Pedersen proof checks both `Q = k_i P_A` and `Kp_i = k_i G` for the same `k_i` on the bound path. Each verified output becomes the next input, starting at independently recomputed genesis. ([`ShuffleArgument.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/ShuffleArgument.java), [`ShuffleCascade.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/ShuffleCascade.java)).
- **Rotation (pre-rotation to MEGAPACKET).** The dual-lock rotation (§2.2 step 2) does **not** permute. It re-keys every community piece in place with one scalar (`uPocket * kCommunity`). For the weighted input and output aggregates `UR` and `VR`, one **batch-DLEQ** checks `VR = s_i UR` and `Kc_i = s_i Kp_i` for the same `s_i` ([`RotationProof.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/RotationProof.java)). Together with the cascade this binds the whole chain from genesis to MEGAPACKET, including two structural requirements: the MEGAPACKET pocket region equals the pre-rotation pocket region byte-for-byte, and its community region equals the rotation output ([`DualLockCascade.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/DualLockCascade.java)).
- **Broadcast + independent verification.** The host broadcasts the proof bundle (`DUALLOCK_BUNDLE`). Each peer recomputes genesis and the pocket/community boundary from its installed hand ring, then verifies the chain against its own `MEGAPACKET` ([`DualLockWire.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/DualLockWire.java)). Clients check their own hand keys and use the ring received in that packet. The host checks and broadcasts the bundle after `MEGAPACKET` and before starting the pocket deal. Each player serves a private or community unlock only after verifying the bundle for that hand’s installed deck. A missing, invalid, mismatched or timed-out proof blocks the unlock. The transport ACK confirms delivery. Each client waits for its own cryptographic verdict.
- **Contribution context and expected keys.** The two proof domains bind the session, cryptographic hand ID, participant, zero-based position, input and output arrays and the expected key or keys. Shuffle steps are ordered with the authenticated host first, followed by the remaining ring in ring order. Rotations use ring order. The bundle must contain exactly one step of each kind per ring member. The host uses commitments from the authenticated cascade responses and its local contributions. Clients use the commitments in their installed `MEGAPACKET` and check that it preserves the hand and key pair they announced. The proof decoder receives its expected keys from that state.
- **Wire and recovery.** `DECK_CASCADE_REQ` and `DECK_ROTATION_REQ` carry the hand ID and the contribution position. Live step proofs start with format byte `0x02` and carry a 64-byte Chaum-Pedersen proof (two little-endian scalars). For shuffle this replaces the final Schnorr proof while the permutation and weighted-sum arguments retain their encoding. The exact-version handshake separates this protocol from earlier versions. The live verifier accepts only version 2 step proofs. Active-hand recovery requires both `SHUFFLE_VERIFIED@1` and `SHUFFLE_CONTEXT@2` in the matching local fossil, so a prior unbound verdict cannot authorize unlocks.
- **Require-the-proof gate.** Every unlock request is gated on `VERIFIED` for the exact installed `MEGAPACKET`. The wait is bounded and a timeout, failed verification, bundle mismatch or omission rejects the request. The initial recovery fossil records the verified deck together with all initial private-card residues. A blind straddler’s deferred residue is saved after the signed decision and unlock. Recovery restores `VERIFIED` from the matching local fossil with both versioned markers written after successful verification. The marker is persisted state, not a MAC or signature, and assumes local SQLite integrity. An older or incomplete fossil cannot bypass the gate.
- **Proof construction.** Remote shuffle proof generation runs asynchronously: each peer returns its locked/shuffled deck and commitments (`DECK_CASCADE_RESP`) and sends the Bayer-Groth step proof separately in `DECK_CASCADE_PROOF`, matched by `hash(deckOut)`. The host collects those proofs within a bounded window (`collectAsyncCascadeProofs` in [`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java)), assembles `DUALLOCK_BUNDLE`, and all peers verify it through the bounded `ShuffleVerificationQueue`. Proof collection and host verification finish before the first pocket unlock request. Client verification runs independently of the socket reader, so it can complete while an unlock request is waiting.

#### Scope of the shuffle analysis

**An unlock and a shuffle answer different questions.** The DLEQ check in §2.5 verifies that one participant removed the lock corresponding to its committed key. The chain also checks the starting deck position and the contributors. The shuffle and rotation proofs cover how the locked deck was constructed. Local hand state determines when a client will help open a position.

The [CoronaPoker paper](https://doi.org/10.5281/zenodo.24279299) separates these results in §§7.1 to 7.5.

- **Reconstruction and rotation.** When the deck transformations are valid and each required lock is removed once, the resulting card is the one at the committed position. For the in-place community rotation, the paper gives a soundness bound for fixed keys and arrays in the ideal random-oracle model.
- **Shuffle verification.** The prover sees the challenge vector before committing to the permuted weights. The paper derives bounds for the aggregate checks. A complete soundness argument for this ordering and the composition of the subarguments remains open. Verifying a permutation does not tell players how randomly it was chosen. A participant who selectively abandons hands can also bias which hands finish.
- **Privacy of the shuffle transcript.** Section 7.4 shows that a public value can distinguish two candidate permutations under the stated assumptions about externally fixed input points. This limits the standalone zero-knowledge claim. The result gives no method for recovering a random 52-card order or reading a hidden card in normal play. A full analysis of privacy across a hand would also have to account for each participant's view, authorized reveals, shared secrets, departures and interrupted hands.

The [reproduction materials](paper-artifacts/README.md) identify the implementation checks and measurements covered by the paper.

#### Matching a response to a participant

Transport attribution is a separate check. The host checks that the responding connection is authenticated as the nickname declared by each remote cascade, rotation, unlock or showdown reply before delivering it to the dealer (§8.4). The asynchronous cascade collector then checks the expected contributor for the output hash and verifies the proof in that contribution's hand and step context. Recipients independently verify the bundle's cryptographic relations against the expected commitments.

### 2.7 Blind straddle: committing before the cards resolve

The under-the-gun seat can post a voluntary **straddle**, a raise placed blind before any hole card is seen. For that blindness to be real rather than a screen convenience, the UTG has to commit its decision before it can resolve its own two cards, otherwise a modified client, or a host sitting in the UTG seat, could peek first and only then decide whether the straddle is worth posting. CoronaPoker enforces this as a **commit-reveal** layered on the same SRA dealing machinery. During the deal the straddler's two pocket slots are dealt with their unlock deliberately **deferred**: no peer strips its lock on them. The straddler signs its decision under a domain-separated context (`"STRADDLE\0"`, payload `HAND_ID || nick || decision`, `signStraddleDecision` in [`PlayerIdentity.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/identity/PlayerIdentity.java)), the host broadcasts it, and **only after every peer verifies that signature** does each peer serve the deferred unlock of its share of those slots, so the straddler always learns its cards strictly after its decision is committed on the wire. The gate lives in the **responder**, not just the asker: each peer refuses to strip the straddler's slot under the ordinary pocket-dealing phase. The responder gate is in the `REQ_SRA_UNLOCK_CHAIN` handler in [`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java), keyed off `Crupier.blindStraddlerSlot`, itself computed from the UTG nick in the seat map, and serves it only under the dedicated straddle phase once the signed decision is verified. Without that responder-side check a hostile host, above all one seated at the UTG itself, could request the unlock through the normal pocket path and read the cards before committing. Host and client derive the same straddler independently, so they agree on which slot stays sealed, and if the deferred release or the signature ever fails the hand **MISDEALS** rather than leaking anything. The signed decision also governs the money, not just the cards: in a fresh hand every peer applies the straddle amount from the straddler's own signed choice, and the straddler itself applies the very decision it signed rather than any separate announcement, so all honest peers converge on exactly the value the straddler committed and no host can override a straddler's signed choice. Bots, which do not sign, fall back to the host-coordinated value. A recovered hand is not re-decided or re-signed: the straddle is replayed from the interrupted hand's saved state.

### 2.8 Verifiable seat draw: committing before the seats are chosen

Where a player sits fixes who acts before whom and, from the head of the permutation, who takes the first dealer button and blinds, so the seating is worth rigging. CoronaPoker draws the seats with a **commit-reveal randomness beacon**, the same shape as the blind straddle (§2.7). Every human peer, the host included, picks a 32-byte secret and first broadcasts only a **commitment** to it, a hash binding the secret to the round and to its own nick, signed under a domain-separated context (`"SEATDRAW\0"`, payload `nonce || nick || commit`, `signSeatCommit` in [`PlayerIdentity.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/identity/PlayerIdentity.java)). Only once every commitment is fixed does anyone reveal, and the seating is then a deterministic function of the combined reveals, a Fisher-Yates permutation seeded by SHA-512 over all of them, computed the same way by every peer ([`SeatDraw.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/SeatDraw.java)). Because each secret is locked before any is shown, no participant, the host included, can choose the result of a **completed** draw after seeing the other reveals, and because every peer derives the order itself the host is not trusted for it. Bots hold no identity key and contribute no entropy, so the permutation simply seats them. Aborting and restarting the whole draw remains an availability and re-roll bias described below and in §9.

The guarantee does not rest on the signature alone. Each peer checks that its own commitment and its own reveal survive **unaltered** in the bundles the host relays back, and the commit and reveal wires are bound to the sender's authenticated connection (§8.4), so a host cannot forge, drop or reattribute a contribution without the affected peer noticing. The commit phase is one-shot per round: once a client has pinned the commitment table and revealed, it refuses any later table under the same nonce, so a host cannot reopen the round and adapt its own commitment after learning everyone's reveals. A host can still abort a round it dislikes and start a fresh one, which buys it a re-roll rather than a chosen result, and every peer that already took part flags a new round unless it is the benign case of the roster having shrunk because a contributor left. On crash recovery the seating is reproduced over the SEATS# wire, and each client cross-checks it against the seat ring it persisted itself, which for a fresh game came from this very draw, tolerating players who joined or left but rejecting any reordering of the seats it already knew, so the seating cannot be quietly rewritten under cover of a recovery. Players who join mid-game are appended to the tail of the ring in an order derived from the current verified ring rather than the host's arrival order, keeping their relative placement out of the host's hands as well.

---

## 3. Channel security

### 3.1 Handshake

When a client connects:

1. The two endpoints run ECDH to derive a raw 32-byte shared secret.
2. The shared secret is passed through [`SecureChannelCodec.deriveChannelSecret`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/network/SecureChannelCodec.java) to derive the channel key material. With a table password it computes `HMAC-SHA512(key = password, msg = shared_secret)`. With no password it falls back to a plain `SHA-512(shared_secret)` (not an empty-keyed HMAC). Either way the 64-byte output is split into a 32-byte AES-256 key and a 32-byte HMAC key.
An **active** MITM that does not know the table password cannot derive the channel key accepted by either endpoint: the channel key is `HMAC-SHA512` keyed on the password over the DH secret, so a wrong password yields a wrong key and subsequent commands fail HMAC verification. This construction is not a PAKE, so use a strong password and the session-key/identity OOB comparison when endpoint authentication matters. With **no** password the fallback `SHA-512(dh_secret)` has no authentication binding. First-contact MITM is out of scope (§9).

### 3.2 Frame format

Every game command on the wire is wrapped as:

```
Base64( HMAC-SHA256(IV || ciphertext, key_hmac)(32) || IV(16) || AES-256-CBC(plaintext, key_aes, IV) )
```

The receiver verifies HMAC-SHA256 over the IV and ciphertext before AES decryption and PKCS5 unpadding. Both text and binary frames use this ordering. The text reader drops frames with an invalid MAC or invalid Base64. A binary authentication exception ends the current socket reader. Plaintext is reserved for heartbeat counters within the signed 32-bit range. See [SecureChannelCodec](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/network/SecureChannelCodec.java) and [NetworkLobbyGateway](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/network/NetworkLobbyGateway.java).

### 3.3 Session-key identicon

The GDX frontend renders a deterministic mosaic from `SHA-256(AES key)` using [`IdenticonFingerprint.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/IdenticonFingerprint.java) and the identicon view in [`GdxFrontendScreen.java`](../modules/coronapoker-gdx/src/main/java/com/tonikelope/coronapoker/gdx/GdxFrontendScreen.java). It is reachable from the waiting room by right-clicking anywhere in the participant list. A client opens the mosaic of its channel with the host. The host opens the per-client grid for all channels. Peers compare the mosaic out of band. Different mosaics mean the handshake was intercepted, and both sides should disconnect.

---

## 4. Per-nick cryptographic identity

### 4.1 Keypair storage

Each install carries an `Ed25519` keypair per nick, stored at:

```
~/.coronapoker/identity_<player_id_hex>.ed25519
```

Where `player_id_hex` is the first 8 bytes of `SHA-256(NFC(nick) UTF-8)` ([`PlayerIdentity.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/identity/PlayerIdentity.java)). The file is created with:

- **POSIX**: `Files.setPosixFilePermissions(rw-------)` (read/write owner only).
- **Windows**: `icacls <file> /inheritance:r /grant:r <user>:(F)`, which strips the inherited ACEs and replaces the file's grants with Full Control for the current account (`user.name`) only.

Identity binding is per-nick, not per-machine: re-using the same nick on the same machine reuses the same Ed25519 key.

### 4.2 Domain-separated signing contexts

Seven application-level contexts are signed under distinct prefixes so a signature collected in one context cannot be replayed in another:

| Context | What it signs |
|---|---|
| `"ACTION\0"` | A `CanonicalActionRecord` (see §5), covering every bet, check, call, fold, raise, all-in, community announce |
| `"RECEIPT\0"` | `HAND_ID \|\| H_final \|\| flags`, the final receipt sent to every peer at the end of the hand |
| `"SHOWDOWN\0"` | `HAND_ID \|\| nick \|\| u_pocket \|\| minCard \|\| maxCard`, with ascending card indices as single bytes |
| `"STRADDLE\0"` | `HAND_ID \|\| nick \|\| decision`, the UTG's blind-straddle commit-reveal decision (§2.7) |
| `"RABBIT\0"` | `HAND_ID \|\| nick \|\| nonce`, authorising the requester's paid Rabbit request |
| `"SEATDRAW\0"` | `nonce \|\| nick \|\| commit`, a peer's commitment in the commit-reveal seat draw (§2.8) |
| `"JOIN\0"` | The join handshake commitment that pins the pubkey on first contact |

The internal spec [`ec-identity-spec.md`](ec-identity-spec.md) covers each context in full detail (replay defenses, encoding rules, what each field commits to).

### 4.3 TOFU & identicon verification

[`SqlIdentityTrustStore.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/SqlIdentityTrustStore.java) records the first public key seen for each nickname. A matching key returns `MATCH`. A replacement returns `CHANGED`, updates the stored key, increments `sessions_count` and clears `verified_oob`. Storage failures are logged and the result then depends on the initial lookup.

A changed key does not block admission. The host checks the six-field `JOIN` payload and self-signature before recording the trust result. Client introductions and roster updates also handle key continuity separately from roster validation. The game logs key changes. GDX shows an additional in-window warning when the previous key was explicitly verified. Compare the new fingerprint through a separate channel before marking it verified again. The identity identicon uses `SHA-256(pubkey)`.

The `$` character distinguishes bot nicknames. The GDX new-game flow removes it from human names, and [`NetworkLobbyGateway.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/network/NetworkLobbyGateway.java) rejects remote joins containing it with `NICKUNAUTHORIZED`. Host-generated bots use `CoronaBot$<number>`.

---

## 5. Canonical action records & `H_t` ratchet

### 5.1 Action record

Every hand action is encoded into a fixed 92-byte record ([`CanonicalActionRecord.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/CanonicalActionRecord.java)):

```
Offset Size  Field           Notes
  0    32    PREV_H          H_{t-1}
 32    16    HAND_ID         16 random bytes from host at hand start
 48    32    PLAYER_ID       SHA-256(NFC(nick) UTF-8)
 80     1    STREET          preflop/flop/turn/river/showdown
 81     1    ACTION_TYPE     fold/check/bet/all-in/community (call→check, raise→bet)
 82     8    AMOUNT_CENTS    int64 BE, cents (host-independent)
 90     2    FLAGS           bit0 is_allin, bit1 is_voluntary
```

For an `ACTION_COMMUNITY` record (a host-signed community-card reveal, §5.3) the `AMOUNT_CENTS` field is repurposed to carry the revealed card ordinals: each card is packed into one byte (`packCommunityCards` / `unpackCommunityCards` in [`CanonicalActionRecord.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/CanonicalActionRecord.java)), up to 3 cards for the flop. The layout is otherwise identical.

Cross-platform reproducibility relies on:

- NFC normalization of the nick before UTF-8 (precomposed vs decomposed unicode parity across OSes).
- Float → cents through `amountToCents` (widens to double before scaling, kills `0.1f + 0.2f` jitter).
- Big-endian for every multi-byte integer.

This encoder is the **single source of truth** for action serialization. Any other path that reproduced the layout inline would be an integrity bug.

**Binding the record to the played action.** Verifying the signature only proves the actor signed *some* record. It does not prove the record matches what they actually played on the live wire (`decision`, `bet`). So after the signature verifies, the receiver also checks that the record's `ACTION_TYPE`, `AMOUNT_CENTS`, `PLAYER_ID` and `HAND_ID` equal what the played action and the receiver's own replicated pre-action state imply (`Crupier.signedRecordBindsToAction`). The amount is recomputed with the exact formula the signer used (`expectedActionAmountCents`: fold 0, check/call to the current bet, bet to the wire target, all-in to bet plus stack). The type maps straight from the wire decision, and the player id and hand id are stable identifiers. Because every peer runs the same formula over the same replicated state, an honest action always matches, so this never fires in a healthy hand. A mismatch (a peer that signs one amount, type or player while playing another) is treated exactly like an invalid signature: a symmetric synth-fold on every receiver plus the `saw_invalid_action_sig` flag, so the closing consensus records it. This closes the gap where a modified client could put a false figure into the signed history while the live pot used the plaintext.

### 5.2 Chain

Each hand opens with `H_0`, a SHA-256 commitment that binds: the domain separator, the `HAND_ID`, the player set, **every peer's per-hand key commitments** `K_pocket = k_pocket * B` and `K_community = k_community * B`, and the cascaded-deck hash. Those `K` commitments are exactly what the verifiable dealing checks its DLEQ proofs against (§2.5). The keys a peer must prove it used are fixed at hand start, in the same chain every peer commits to. The **exact byte layout** ([`HandStateChain.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/HandStateChain.java) `start`) is specified once in [`ec-identity-spec.md`](ec-identity-spec.md) §5.1, the single source of truth for the format.

Then every action ratchets the chain:

```
H_{t+1} = SHA-256(record_t || sig_t)
```

The deck commitment inside `H_0` binds the chain to the *exact* permutation produced by the cascade, so peers that walked a different cascade end up with a different `H_0` and their chains diverge on the very first absorb.

Signatures land **inside** the ratchet: tampering with a record OR with the signature breaks `H_{t+1}` for every observer.

### 5.3 Host-signed community announcements

The same record format covers community-card reveals (`ACTION_COMMUNITY`). The host signs the announcement. Every recipient verifies and absorbs. Without this, a hostile host could announce a different flop to different peers and leave no chain-level evidence. With this, the announcement is part of `H_t`, so the divergence becomes observable in the receipt.

### 5.4 Terminal settlement record

After the last action and community reveal, each peer folds the hand's **settlement** into the chain as a terminal record: the per-player amounts contributed to the pot and paid from it, plus the odd-chip remainder. Every peer computes the settlement independently from the same inputs (the showdown cards it verified against genesis and the bets already committed in the chain), so honest peers produce the same table, and a peer that reports a different payout diverges on `H_final`.

```
settlement_v2 = HAND_ID(16) || VERSION(0x02) || N(uint8)
             || per participant, sorted by PLAYER_ID:
                  PLAYER_ID(32) || bote_cents(int64 BE) || pagar_cents(int64 BE)
             || opening_remainder_cents(int64 BE)
             || closing_remainder_cents(int64 BE)

H_final = SHA-256("SETTLE\0" || H_t || settlement)
```

Amounts are finite, non-negative integer cents (chip precision, host-independent) and participants are sorted by `PLAYER_ID`, so map iteration order never changes the bytes ([`SettlementRecord.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/SettlementRecord.java) is the single source of truth for the layout). Before encoding, signing or durable close, `SettlementRecord.amountsBalance` enforces with overflow-safe arithmetic:

```
Σ pagar_cents + closing_remainder_cents
    = Σ bote_cents + opening_remainder_cents
```

Invalid, negative, out-of-range or unbalanced money fails closed. The current protocol has a single settlement encoding: v2. The record carries no separate signature. It rides the closing receipt, whose Ed25519 signature already covers `H_final`.

---

## 6. Receipts & consensus

At the end of the hand every currently expected human ring member emits a **receipt**. Bots have no independent identity and a participant whose departure was observed is excluded because it cannot sign a future close. The departed participant's community testament independently determines whether the hand can finish or must MISDEAL:

```
HAND_ID(16) || H_final(32) || flags(1) || sig(64)   =  113 bytes
```

Where:

- `H_final` is the final value of the `H_t` ratchet, closing over the terminal settlement record (§5.4) after the last action and community reveal, so a matching `H_final` attests agreement on the pot payout as well as the action history and board.
- `flags.bit0` is set if the peer observed any invalid Ed25519 signature during the hand.
- `flags.bit1` is set if the peer could **not** confirm the honest-shuffle proof (`DUALLOCK_BUNDLE`, §2.6) for this hand's deck. This binds the verifiable-shuffle verdict into the signed record, so the receipt attests deck honesty, not just action agreement. A peer clears the bit when it checks the bundle (client), when it verifies and delivers the full-chain proof before dealing (host), or on recovery only when the matching local fossil contains `SHUFFLE_VERIFIED@1` and `SHUFFLE_CONTEXT@2`. Otherwise the bit stays unverified.
- `flags.bit2` **qualifies** bit1: it is set only when the peer expected a proof (a fresh deal, not a recover) and **no** `DUALLOCK_BUNDLE` ever arrived for this deck. It distinguishes a host that **withholds** the proof (bit1+bit2, suspicious, even if only some peers are starved) from a **slow peer** whose bundle did arrive but whose verification queue has not finished yet (bit1 only, benign, self-correcting). The reception marker is set when the command arrives, before parsing, so an extremely slow verifier never trips bit2.
- `sig` is `Ed25519(privkey, "RECEIPT\0" || HAND_ID || H_final || flags)`. All flag bits are inside the signed payload, so a host relay cannot strip them.

The host gathers receipts from the currently expected human signers and relays the available signatures to each recipient in a `HANDVERIFY_RELAY_V1` batch. A recipient checks every entry before accepting the batch. It also broadcasts `HANDVERIFY_RESULT` with the hand ID and its decision. Clients require an OK for that hand as well as their own successful receipt verification. The consensus check ([`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java), `computeExpectedConsensusSigners`, `waitForHandverifyTrigger` and the surrounding consensus loop) reports the strongest anomaly it finds, in priority order: **divergent** `H_final` (alert) > **missing** expected receipt (warning) > `flags.bit0` **invalid-sig-seen** (warning) > `flags.bit1+bit2` **no-shuffle-proof** (warning) > `flags.bit1` alone **deck-pending** (silent) > clean (info).

`DIVERGENT`, `MISSING` and `INVALID_SIG_SEEN` are gating failures. Consensus returns false, transmission ends, and neither `sqlUpdateHandEnd` nor the post-hand reset/advance runs. The already-computed payout objects remain intact in memory and the SQL hand stays open for recovery. This stage deliberately does not refund or settle a second time. `DECK_NO_PROOF` and `DECK_UNVERIFIED` remain forensic receipt outcomes that allow close because the separate proof gate already blocked unlocks before the local shuffle verdict. A clean OK still requires every signature to verify, every `H_final` to match and every flag to be clear.

Every consensus anomaly is logged into `disputed_hands` (`DIVERGENT`, `MISSING`, `INVALID_SIG_SEEN`, `DECK_NO_PROOF`, `DECK_UNVERIFIED`). A local conservation failure occurs earlier and emits no receipt. In all settlement-consensus gating cases, the hand is preserved open rather than unwound, providing recoverable state without risking a double settlement.

A voluntary table exit interrupts a pending hand verification and leaves the hand open for recovery. The host orders the closing verdict and the exit broadcast through the same transport lock. If the closing verdict is confirmed first, the dealer can finish persisting the settlement during teardown. Verified evidence of a security incident still follows the incident contract below.

### 6.1 Fatal Zero Trust incident contract

Fatal security exits share one product contract even though their financial
rollback depends on the phase in which the anomaly is detected. Before the
table can navigate away, CoronaPoker records a complete English evidence report
in `disputed_hands`, mirrors the exact report to
`logs/zero_trust_evidence_<timestamp>.log`, prints it between explicit evidence
delimiters in the persistent game log and debug output, classifies the session
as `FAILURE`, and waits for the player to acknowledge the Zero Trust alert.
The alert takes priority over preparation and closing overlays and other
table dialogs.

![Example Zero Trust alert in English on a CoronaPoker table](screenshots/zero-trust-en.png)

| Detection family | Example | Hand state after rejection | Multiprocess certification |
|---|---|---|---|
| Pre-settlement cryptographic abort | verified-deal gate rejects before betting | Refund and close as MISDEAL | `preSettlementCryptoAbortAlertsPersistsEvidenceAndClosesTheHand` |
| Local security lockdown | invalid SRA cascade, rotation or unlock proof | Preserve the open hand for recovery | `localSecurityLockdownAlertsPersistsEvidenceAndPreservesTheHand` |
| Settlement receipt consensus | divergent, missing or invalid signed receipt | Preserve the open hand for recovery | `divergentReceiptStopsAsRecoverableFailureWithCompleteEvidence` and its receipt variants |
| Authenticated between-hand boundary | malformed or inconsistent next-hand balance snapshot | Reject the already-closed boundary and do not start another hand | `authenticatedHandBoundaryRejectionAlertsBeforeTransportClose` |

The tests do not accept process termination as proof. They assert that the alert
appears before shutdown, that the process remains alive until an explicit ACK,
that SQLite, evidence file and persistent debug log contain the report, that the
session ends as `FAILURE`, and that the SQL hand is open or closed exactly as
required by the phase. Existing hot-join consensus scenarios additionally prove
that a newly admitted signer participates in the next active hand while a
warming observer neither signs nor fabricates local evidence.

---

## 7. Crash recovery and live hot join

### 7.1 SQLite checkpoint

Per-hand balance snapshots, actions and cascade outcomes are persisted to a local SQLite database (`~/.coronapoker/coronapoker.db` typically). `HandCreateTransaction` atomically inserts the hand and its complete balance roster, and publishes the generated hand id only after commit. `HandCloseTransaction` atomically closes a normal hand or MISDEAL together with the exact final/refunded roster, requiring strict row counts. Any failure rolls back and prevents backup, play-time accounting and hand advancement. Startup migration rejects null player identities, deterministically keeps the newest legacy duplicate, and enforces `UNIQUE (id_hand, player)`.

The tables of interest:

- `game`, `hand`: game and hand metadata, including BUYIN, blinds, dealer/SB/BB nicks, `hand_id_b64` (cryptographic HAND_ID), and `preflop_players` (the b64-encoded nick list of who sat down preflop).
- `balance`: per-hand player stack snapshots.
- `action`: every action as a canonical record, with the signing peer's signature alongside.
- `showdown`, `showcards`, `permutationkey`: showdown evidence (signed pocket-key reveals included).
- `hand_state`: the **hand fossil**, see §7.2.
- `disputed_hands`: receipt anomalies (see §6).
- `known_identities`: TOFU-pinned Ed25519 pubkeys.

### 7.2 Hand fossil

The fossil is a single row keyed by `id_game` (INSERT OR REPLACE) containing everything the peer needs to resume mid-hand:

| Tag | Contents |
|---|---|
| `ORDER@` | b64-encoded nick list defining the ring permutation |
| `FULLMEGAPACKET@` | The cascaded deck after every peer's lock pass |
| `SRAKEYS@` / `SRAKEYS_COMMUNITY@` | The local peer's pocket / community unlocks |
| `COMMITMENTS@` | The ring's per-peer key commitments (`K_pocket`, `K_community`), so recovery rebuilds the exact same `H_0` and the recovered action chain still verifies against it |
| `BOTKEYS@`, `BOTKEYS_COMMUNITY@`, `BOTVISUAL@` | Equivalents for any local bots in the ring |
| `POCKETS@` | Single-locked pocket residuals received from peers (for showdown verification) |
| `VISUAL@` | The local peer's visible hole cards |
| `RIT@` | Run-it-twice vote state (vote done, agreed, all-in street) so a recovered hand replays both boards |
| `STRADDLE@` | Whether the UTG seat posted a voluntary straddle this hand, so recover reposts it |

`RIT@` and `STRADDLE@` are mandatory, single-occurrence current-protocol fields for every active participant's recovery. Recovery never migrates or default-fills an older or incomplete fossil. A missing, duplicated or malformed field terminates that recovery instead of guessing a decision or silently degrading an active player to an observer.

Source: [`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java), `guardarFosilSRA`. The fossil never contains another peer's pocket scalars, so reading it does not leak anything that would not be revealed at showdown anyway.

### 7.3 Resume flow

On `continue-last-game`:

- The host reads SQLite, rebuilds dealer/SB/BB and re-derives blinds, and broadcasts a `RECOVERDATA` payload to every reconnecting client.
- Each client reads its own SQLite, loads its fossil (if any), re-injects the SRA state, then absorbs the persisted actions to rebuild the `HandStateChain` and verify signatures along the way.
- Recovery is **per-peer**. Cross-checking `preflop_players` from the host map against the authenticated local nick distinguishes a returning participant in the recovered hand from someone who was not part of it ([`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java) `recuperarDatosClavePartida` client branch). A peer outside that hand may observe public state but cannot acquire private cards or an action in progress.
- The RECOVERDATA payload is deserialized with a strict `ObjectInputFilter` that allow-lists only the map scaffolding and boxed primitives it actually carries (`HashMap` and its internals, `Map.Entry`, `String`, `Number` and the numeric / `Boolean` boxes, plus the primitive types) and denies everything else, capped at 10 MB, 20 levels deep, and 10 000 references / array elements max. This blocks classic Java deserialization gadget chains.

### 7.4 Live hot join

Live hot join is a separate active-table path rather than a shortcut through
crash recovery. The policy is enabled by default when a table is created. The
host may change it while the game is running, and that change applies to later
connection attempts without ejecting anyone already admitted.

Admission still passes the normal exact-version gate, encrypted channel setup
and persistent Ed25519 identity proof. A reconnecting nick must prove ownership
of the same identity. Reusing only the visible nick is not enough to take over a
seat or its stack.

An accepted peer enters as **WARMING UP** for the current hand. The host sends
one authoritative public `HOTJOIN_STATE` snapshot followed by the same ordered
public presentation events used by incumbent GDX tables. The bootstrap includes
the canonical seat order, folded and active state, remote card backs, revealed
community cards, pot and bets, current action timing, pause state and public
showdown or all-in information. Events that race the snapshot are buffered and
released only if they are newer than its sequence frontier, so the client
cannot rewind an already reconstructed scene.

WARMING UP is not an ordinary spectator role and not a member of the current
hand's cryptographic ring. The peer receives no private cards, sends no betting
action, cannot rebuy and does not sign the current hand. At the next eligible
hand boundary the seat joins the normal game and cryptographic ring. A player
who leaves forfeits future actions in that hand. A committed all-in still
qualifies for its pots. An authenticated returning identity keeps its existing
stack and enters as WARMING UP for admission at a later hand boundary.

### 7.5 Live socket replacement

A live client reconnects to the same session and proves possession of the
original channel key. The replacement uses fresh channel keys. The host keeps
the seat for 45 seconds after detecting socket loss, and the client has an
independent retry budget of 80 seconds by default. Each pending game command
keeps its original wire ID, so an authenticated replay can be acknowledged
without applying the command again.

A definitive loss is tied to the closed logical connection. A pending
entrant can be retired and replaced by a fresh authenticated join. When an
active peer is definitively lost, the host orders a MISDEAL on the dealer
thread. The dealer refunds the affected bets and persists the recovery
checkpoint before the table continues through the recovery flow.

---

## 8. Reacting to a cryptographic / security failure

Every cryptographic check has a **defined, role-aware reaction**. The reaction depends on **who detects the fault** (a client and the host have different tools) and on **what is at stake** (one peer's data vs the whole table). All reactions **presume good faith**: an anomaly may be a software bug, not an attack, so the engine never accuses anyone and always prefers the *least destructive* response that still keeps honest players safe.

### 8.1 The six reactions

| Reaction | What it does | Who can use it |
|---|---|---|
| **SILENT-REFUSE** | Drop the operation and log it. No user-facing signal for a benign race. A security-significant refusal is escalated to SOFT-WARN or higher so it is never silent | host & client |
| **SOFT-WARN**: `warnSuspiciousHost` / `warnMaliciousPeer` | Inform the user, name the suspect, strongly recommend leaving (client side), **keep playing** | host & client |
| **FORFEIT** | Kill **one** peer's hand (its cards stay sealed and it cannot win the showdown), and the hand settles for everyone else | host only |
| **MISDEAL**: `cancelarManoYDevolverApuestas` | Refund and atomically close the local hand, stop transmission, then route the host to recovery (or final exit in zero-trust mode) | host & client |
| **AUTO-EXPEL**: `markExitAndNotify` + `socketClose` | Remove **one** abusive peer and keep the table running. Deterministic protocol/liveness violations can invoke it directly. Structurally valid high traffic reaches it only after the host approves the anti-DoS warning | host only |
| **HARD-LOCKDOWN**: `triggerSecurityLockdown` | Freeze balance, blacklist the peer, close the socket, **end the game for this side** | host & client |

A client can execute the same local refund/atomic MISDEAL close after a global deal failure, but it cannot FORFEIT or AUTO-EXPEL another seat. Both sides stop transmission. The host coordinates recovery or final exit. AUTO-EXPEL remains the availability counterpart of FORFEIT when a fault can safely be isolated to one peer.

### 8.2 The decision rule

1. **Benign race**: state not ready yet, or a stale / out-of-order message the protocol naturally produces → **SILENT-REFUSE**.
2. **A client detecting the host:**
   - The host is **provably attacking *me*** to read my cards, whether asked to strip a point in my own pocket slot, GATE 6 (a community strip that reveals genesis early), blinded-decryption oracle, or a chain not anchored to the committed `MEGAPACKET` → **LEAVE** (hard-lockdown my own side).
   - An anomaly **already neutralised by refusing**, which could be a bug, such as a missing or failing shuffle proof (§2.6), a repeated rotation (anti-replay), a payload that is malformed *over the authenticated channel* → **SOFT-WARN**.
3. **The host detecting a peer:**
   - The **hand cannot complete** because a needed unlock/chain did not arrive, or a peer left without a testament → **MISDEAL**.
   - The fault is **isolated to one peer's data**, where its showdown key or reveal won't resolve to a genesis card, or its signature is malformed → **FORFEIT that peer** (its cards stay sealed, the hand settles without it). This is the proportionate response the philosophy reserves for "could be a peer bug": it does not punish the honest players at the table.
   - The fault proves the **global board/deck is forged**, whether a community announcement that disagrees with the unlocks, a cross-recipient fork, plaintext ≠ SRA-decrypt → **MISDEAL** (the board is bad for everyone). **HARD-LOCKDOWN** only if it proves the engine itself is compromised.

### 8.3 Dealer security reactions are visible, and they name the suspect

Every dealer-level ZERO-TRUST warning above a benign SILENT-REFUSE surfaces on three channels at once:

1. A **debug log** line through `java.util.logging` for the author reading the logs.
2. A **critical line in the native GDX registro**. `GdxGameLogFormatter` recognises the translated ZERO-TRUST marker (`zero_trust.security_alert`, `zero_trust.suspicious_alert` or `zero_trust.peer_alert`) and renders it as white text on a dark-red row, so the incident stands out from normal play. The same critical treatment is retained from the last Swing release for a cancelled hand, lockdown, invalid action signature and divergent/incomplete cryptographic close.
3. A **native in-window GDX popup** for the player at the table, routed through `GdxGameDialogSink` as a `ZERO_TRUST` dialog.

The alert **names the suspect** whenever there is one. On a **client**, the party that deals and coordinates is the host, so `warnSuspiciousHost` / `triggerSecurityLockdown` prepend `SUSPECT: host "X"`. On the **host**, the party at fault is a peer, so `warnMaliciousPeer` prepends `SUSPECT: player "X"`. The FORFEIT and MISDEAL sites choose the direction from `isPartida_local()`, so the same anomaly points at the host on a client and at the peer on the host. A benign-race SILENT-REFUSE names nobody because there is no incident to attribute.

The warning is shown **once per distinct anomaly per game** (`warnSuspiciousHost`), or once per **(peer, anomaly)** per game (`warnMaliciousPeer`). This matters twice over. A later, *different* anomaly is never swallowed by an earlier one. And an active attacker cannot turn the visibility itself into a popup flood, which would be a self-inflicted denial of service. The one deliberate exception is `warnDeckUnverified`, which dedups **per hand**: a deck that fails its honest-shuffle proof should never happen in a legitimate game, so every affected hand earns its own alert.

The transport's pre-authentication admission guard deliberately does **not** open one popup per refused handshake. Doing so would expose extra feedback to an unauthenticated sender and let traffic abuse become a popup flood. Repeated structurally malformed protocol or cryptographic handshakes from one address can instead create a host-local block for the current lobby. Ordinary capacity pressure, a full table or a valid authentication refusal never creates that block. The one block list is available from both the waiting room and the in-game quick bar and shows the IP plus the last authenticated nickname when one is known.

Once a table exists, unusually high authenticated traffic is **observed, not punished automatically**. A warning is raised only after three consecutive excessive one-second frame windows (currently more than 512 frames or 64 MiB per window), or after more than 64 voice operations in ten seconds. Valid frames, voice and statistics traffic continue through the normal protocol while the host decides. Choosing **No** leaves the peer connected and resets the observation counters. Choosing **Yes** sends a best-effort notice, closes only that peer, routes the loss through the normal dealer/misdeal path and blocks the source IP until the hosted lobby ends. Nothing is frozen or blocked before approval. The modal's **No mostrar estos avisos** switch is the inverse of **Ajustes → Información → Mostrar avisos anti-DoS** and can be changed again during the game.

### 8.4 Denial-of-service resistance

The threat here is different from cheating. The adversary is a peer who already passed the AES + HMAC channel (an invited colleague running a modified client) and tries to **exhaust or freeze** the table rather than read cards or forge results. Liveness answering a PING is not the same as making progress. Three layers contain this risk. Structural violations and missing protocol progress still have deterministic safety reactions. High traffic that remains structurally valid is deliberately host-governed so a legitimate burst cannot expel an honest player by itself.

**1. Identity binding at the choke point.** `NetworkLobbyGateway.Transport.receiveText` authenticates the source through the connection and applies the `GameCommandGate` direction and replay checks. `GameChannel.Inbound` keeps the authenticated nickname separate from the command text. `CoreGameTableFactory.dispatchParticipantResponse` compares the Base64-decoded nickname bytes against the authenticated nickname's UTF-8 bytes before `DECK_CASCADE_RESP`, `DECK_CASCADE_PROOF`, `DECK_ROTATION_RESP`, `RESP_SRA_UNLOCK_CHAIN` or `RESP_SHOWDOWN_KEY` can reach the dealer mailbox. A discrepancy closes that logical client connection and signals definitive peer loss to the host. Later rejection of a queued reply uses the same source-specific callback. The lobby `CONF` confirms delivery to the ordered channel. Dealer acceptance still requires the expected contributor, payload and applicable proof or signature checks. Other participant-bearing commands have their own handlers.

**2. Structural bounds plus passive traffic monitoring.** Text and binary frames retain hard byte limits, strict codecs and bounded pending queues, so malformed or oversized input cannot request unbounded allocation. After authentication, a per-peer monitor counts frame rate, byte volume and voice operations using deliberately generous windows. Crossing a threshold does **not** discard a valid frame, throttle the statistics database, close the socket or add an automatic strike. Statistics messages are processed synchronously per connection, so ordinary TCP backpressure bounds their producer without silently losing an import batch. A sustained excess instead creates at most one pending host decision for that peer and incident type. The host can forgive and reset the counters, or explicitly expel and block the IP for the remainder of the lobby. Suppressing the UI warnings suppresses only the prompt. It does not weaken frame sizes, codec validation, queue bounds, identity binding or progress deadlines.

One layer earlier, before any peer is authenticated, `ConnectionAdmissionGuard` bounds concurrent handshakes globally and per source address. A fresh connection proceeds to its EC key exchange only while capacity is available. Global exhaustion or excess concurrent attempts from one address are refused immediately and do not create a block by themselves. This distinction preserves legitimate full-table tests and invited players who share one NAT address.

Repeated **malformed protocol or invalid-cryptography** handshakes from one address within the configured window create a block for the current hosted lobby. Successful authentication clears that address's rejection history. Active blocks are host-local and are never broadcast to peers. The host can inspect their address and last known nickname in the same list from the waiting room or the in-game quick bar, and can remove a block after a confirmation. Those controls remain hidden when no block exists. This contains repeated hostile pre-authentication work without turning ordinary capacity pressure, valid shared-NAT use or a full table into a ban. An approved authenticated expulsion blocks the public source IP for the same lobby, so another legitimate user behind that NAT would also be unable to rejoin. That trade-off is intentional and visible to the host.

Remote avatars have a separate pre-rasterization choke point (`AvatarIO`). Strict Base64 and decoded-byte caps are checked before allocation. PNG/JPEG/GIF metadata is inspected without rasterizing and bounded by dimensions, frame count, logical GIF canvas and total canvas work. Files and thumbnails live in one owned room-session directory with serialized close/write/delete lifecycle. All four remote ingress paths use this helper. Clients also apply `MAX_PARTICIPANTES`, exact/NFC collision checks and atomic admission to `NEWUSER` and every `USERSLIST` entry before avatar allocation. An impossible host roster closes the channel.

**3. Progress deadlines.** A peer that answers PING but withholds a message the table is blocked on could otherwise freeze it. The security-critical host-side waits below carry a **generous, pause-aware progress deadline**. On expiry the withholding peer is AUTO-EXPELLED or the hand MISDEALS through the same deterministic path a genuine disconnect uses. Five deadline families cover those waits:

| Wait | Deadline behaviour |
|---|---|
| SRA cascade response (`requestRemoteCascade`) | deadline, then MISDEAL (peer alive) or restart without it (peer gone). Repeated refusal AUTO-EXPELS |
| SRA unlock/rotation response | deadline, then the phase fails explicitly. The hand MISDEALS and repeated refusal can AUTO-EXPEL |
| `HAND_READY` between hands | deadline, then AUTO-EXPEL |
| Remote betting `ACTION` | deadline gated on the think-time limit, then AUTO-EXPEL |
| Synchronous broadcast ACK (`broadcastGAMECommandFromServer`, plus the two recovery broadcasts) | deadline, then AUTO-EXPEL |

The deadlines allow time for ordinary cryptographic work. A table pause
defers progress checks. Several protocol waits also defer them while a
required peer is reconnecting, up to the hard cap for repeated reconnects.
During betting, the action deadline follows the same pause and timeout
conditions as the acting player's countdown. With the think-time limit
disabled, the host can intervene manually if a player stalls the table.
Clients bound the wait for the host's `HANDVERIFY` trigger using the reconnect
and broadcast budgets. Recovery broadcasts use the broadcast deadline.

Because a single refusal or one slow reveal might be a bug, the deadlines respond proportionately. The cascade and rotation MISDEAL first and only AUTO-EXPEL a peer once its refusals over the game reach a strike threshold (`MAX_DEAL_REFUSAL_STRIKES`). A same-version client never produces invalid crypto or withholds past the deadline, so repeated refusals are unambiguous. This keeps a one-off hiccup from removing anyone while still stopping a peer from looping MISDEALs forever.

The three layers, the six-tier reaction ladder and the withheld-message AUTO-EXPEL flow are drawn together in the [denial-of-service diagram](#denial-of-service-resistance-and-the-reaction-ladder) at the top of this document.

---

<a id="9-what-this-does-not-defend"></a>

## 9. Practical limits and player choices

### Identity and control of the device

- **First contact and key changes.** A valid join signature identifies the owner of the presented key. A trusted fingerprint comparison connects that key to the person you intended to invite. A table password authenticates access to the shared session. Everyone who knows it shares that credential.
- **Access to the computer.** A person who can read a player's private identity file can sign as that player. Protect the operating-system account and any copies of the key. A participant who shares their screen can also disclose private cards.

- **Timing side channels in the SRA engine.** The pure-Java Ristretto255 engine uses primitive 5×51 field arithmetic and fixed-width scalar decomposition on common protocol paths, with `BigInteger` at boundaries and for uncommon operations. Its scalar multiplications still use secret-dependent branches and table lookups. Lock scalars are ephemeral and reused across operations within a hand. Network and scheduling noise complicate remote measurement, but the implementation makes no constant-time guarantee and the protocol tests do not measure side-channel resistance. The threat model focuses on a modified remote peer. Local process and CPU observation are outside its scope.

### Agreement and availability

- **Collusion.** Signed receipts expose disagreements about a hand. They cannot establish whether players shared cards or coordinated their decisions outside the game. A group presenting one consistent account may agree on it even when acting together. Missing or divergent required receipts block durable close.
- **Unlimited thinking with the think-time limit disabled.** When the table turns the think-time limit off, the game allows a player to think for as long as they want, on purpose. The host cannot then tell a slow human apart from a peer withholding its action, so it imposes no betting deadline in that mode. A player who stalls the table this way is removed with a **manual kick**, not automatically.
- **A hostile host making a client's table unpleasant.** Hard frame sizes, strict codecs, bounded queues and synchronous per-connection processing contain malformed or unbounded binary work. Valid high-rate traffic can continue within those structural limits. A hostile host can refuse to deal, stall the game or deliberately consume bandwidth. Clients can leave the table.
- **Repeated disconnects or pauses.** A real reconnect grants the peer a fresh socket. Several protocol deadlines cap the time that repeated reconnects can defer progress. The host can resume a paused game or remove a player whose timeout is blocking the table.

### What other participants and services can see

- **Human players and bots.** The host can open its own cards and holds the keys for every bot it runs locally. The protection against the host reading an opponent's cards applies to human opponents who keep their own keys.
- **Voluntary reveals and departures.** A player who chooses to show cards releases the signed private-card opening. On a controlled exit, the client can release its community unlock for the entire remaining board so play can continue. This removes that player's independent check on future streets. An independent player who remains in the hand still checks each street. If the host controls all remaining keys, there is no independent check left. A player leaving while already all-in also supplies a signed private-card opening to resolve the pot. See the [EXIT message](ec-identity-spec.md#48-events-not-in-the-chain) and `buildLocalExitCommand` in [`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java).
- **Contested showdown.** Contenders release their pocket keys so each peer can check the winner independently. When the optional *I Want To See The Hand* rule is enabled, auto-muck can hide a losing hand on screen. A modified client can reconstruct those cards from the showdown data. This happens after betting has ended and reveals no additional cards during that hand's betting rounds. Players should treat hands that reach a contested showdown as available to the other participants.
- **Optional speech.** Google Translate text-to-speech sends text for fast-chat readout to `translate.google.com`. Turn off this feature to avoid those requests.

---

## 10. Reading the code

If you want to follow any of the above end-to-end:

- SRA group + verifiable-dealing engine (Ristretto255): [`crypto/`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/), with `Fe25519`, `Scalar25519`, `EdwardsPoint`, `Ristretto255`, `RistrettoSRA`, `Dleq`, `VerifiableUnlock`, `DealChain`
- Verifiable shuffle (§2.6): [`crypto/`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/crypto/), with `ShuffleArgument`, `ShuffleCascade`, `RotationProof`, `DualLockCascade`, `DualLockWire`, `ProofCodec`, `PedersenVectorCommit`, `MultiplicationProof`, `ProductArgument`, `PermutationArgument`, `WeightedSumArgument`
- Shuffle primitive: [`DeterministicShuffle.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/DeterministicShuffle.java) (`shuffleDeck`)
- Cascade orchestration, recovery, proof gate, lockdown and progress deadlines (§8.4): [`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java) (`awaitShuffleProofGate`, `triggerSecurityLockdown`, `requestRemoteCascade`, `readActionFromRemotePlayer`, `broadcastGAMECommandFromServer`)
- Structural inbound bounds, host-governed traffic monitoring, block management and identity binding: [`NetworkLobbyGateway.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/network/NetworkLobbyGateway.java), [`InboundTrafficGuard.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/network/InboundTrafficGuard.java), [`GameChannelPeerController.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/game/GameChannelPeerController.java), and [`Crupier.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/Crupier.java)
- Channel encryption: [`SecureChannelCodec.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/network/SecureChannelCodec.java)
- Identity layer: [`PlayerIdentity.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/identity/PlayerIdentity.java), [`GameIdentityProtocol.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/identity/GameIdentityProtocol.java), and [`SqlIdentityTrustStore.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/SqlIdentityTrustStore.java)
- Action record format: [`CanonicalActionRecord.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/CanonicalActionRecord.java)
- Hash chain: [`HandStateChain.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/HandStateChain.java)
- Identicons: [`IdenticonFingerprint.java`](../modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/core/IdenticonFingerprint.java) and the GDX view in [`GdxFrontendScreen.java`](../modules/coronapoker-gdx/src/main/java/com/tonikelope/coronapoker/gdx/GdxFrontendScreen.java)

Deepest spec (motivation, design rationale, wire encoding tables) for the identity layer: [`ec-identity-spec.md`](ec-identity-spec.md).

</div>
