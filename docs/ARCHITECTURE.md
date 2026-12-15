<div align="justify">

# CoronaPoker architecture

CoronaPoker is a libGDX desktop application. Poker rules, network
protocols, persistence and security live in a renderer-independent core. The
GDX module owns presentation and user input. Maven enforces this dependency
direction and packages the modules as one runnable application.

![CoronaPoker class architecture](diagrams/coronapoker-frontend-uml.png)

The editable source is
[`coronapoker-frontend-uml.drawio`](diagrams/coronapoker-frontend-uml.drawio).

## Process entry point

The executable entry class is
`com.tonikelope.coronapoker.gdx.GdxLauncher`.

The application startup path is:

```text
GdxLauncher.main
  -> CoronaPokerBootstrap.createApplication
  -> CoronaPokerApplication
  -> GdxApplicationShell
  -> GdxFrontendScreen
```

`CoronaPokerBootstrap` creates the process services and returns a
`CoronaPokerApplication`. `GdxApplicationShell` owns the libGDX window and
switches between the frontend screens and the poker table. `GdxFrontendScreen`
renders the menu, setup, waiting room and statistics views.
`CoronaPokerGdxTable` owns the active table scene and its final balance
summary.

## Lobby and table creation

`NetworkLobbyGateway` opens the host or client transport and creates a
`LobbySession`. The lobby session owns the lobby state, commands and transport,
maintains the participant roster and publishes one `TableSession` when the
peers agree that the game can start.

```text
GdxFrontendScreen
  -> NetworkLobbyGateway
  -> LobbySession
  -> CoreGameTableFactory.create
  -> TableSession
  -> GdxApplicationShell
  -> GdxTableRenderer
  -> CoronaPokerGdxTable
```

`CoreGameTableFactory` constructs the authoritative table graph. This includes
the dealer, player controllers, network peers, transport, database adapters and
the renderer-neutral table bridge. The GDX module contains no second poker
engine.

### Preparing the first view change

`GdxApplicationShell` advances table creation in steps while the lobby remains
visible. `CoronaPokerGdxTable` prepares both views, including the perspective
programs, surface, chip stacks and card layers. On supported drivers, shader
preparation overlaps chip texture uploads. The opening pass uses the existing
offscreen background and two card backs. It clears the temporary pick geometry
and invalidates the background before play.

The saved view selects the initial camera position. Both views reuse the
prepared renderer. Resizing, changing the deck or changing a stack can still
require layout or buffer updates. The startup presentation has its own shorter
creation path. See the [GPU checks](TESTING.md#table-rendering-and-audio-checks).

## Table boundary

The table boundary lives under
`modules/coronapoker-core/src/main/java/com/tonikelope/coronapoker/table`.
These types contain no libGDX classes.

### TableSession

`TableSession` exposes a prepared table to the application shell while the
publishing `LobbySession` remains its lifetime owner. It contains:

- the initial `TableSnapshot`
- the `TableCommandSink` used by the frontend
- the `TableEventBridge` used by the engine
- the starter that begins the dealer after the table scene is ready
- the resources closed when the table ends

`TableSession.attach(renderer)` performs the following sequence:

1. Attach one renderer.
2. Open it with the initial snapshot.
3. Wait for the frontend to report that the scene is ready.
4. Start the engine.

The engine cannot publish the first hand event before the GDX table exists.

### Commands from GDX to the core

The table controls submit typed `TableCommand` values through
`TableCommandSink`.

```text
CoronaPokerGdxTable
  -> TableCommandSink.submit
  -> CoreGameTableFactory command adapter
  -> Crupier and player controllers
```

A command is a request. The core validates it and remains authoritative for
the game result.

### Events from the core to GDX

The engine publishes immutable `TableVisualEvent` values through
`TableEventBridge`.

```text
Crupier
  -> TableEventBridge.publish
  -> TablePresentation
  -> GdxTableRenderer.render
  -> CoronaPokerGdxTable.acceptEvent
```

`TableEventBridge` attaches one `TablePresentation`. The presentation assigns
monotonic sequence numbers, queues events while the renderer is opening and
preserves their delivery order. `GdxTableRenderer` then transfers each render
call to the libGDX thread. Neither class decides poker rules. Operations that
return a `CompletionStage<Void>` define an animation barrier at a specific
point in hand progression, such as dealing or payout. They do not transfer game
authority to the renderer.

### Snapshot and event model

`TableSnapshot` contains the complete state required to open a table. Ordered
events carry later state changes. GDX renders and animates its local scene every
frame. It does not request or copy a full snapshot every frame.

The boundary therefore has a small runtime cost:

- one snapshot when the table opens
- one typed command for each user action
- one typed event for each relevant game state change
- an animation completion only where the engine must wait for presentation

### Live hot join cutover

Live hot join uses the same table scene, renderer and ordered event path as an
incumbent player. It does not create a reduced GDX game for the warming client.

When the host accepts an authenticated connection during an active hand,
`NetworkLobbyGateway` admits that identity in the explicit warming role. The
host then sends one complete public `TableSnapshot` through `HOTJOIN_STATE`.
`CoreGameTableFactory.HotJoinSync` buffers any newer public visual events while
that snapshot is in flight and follows it with the ordered `HOTJOIN_EVENT`
tail. Events already represented by the snapshot are discarded at the
cutover, which prevents an older deal or fold event from repainting newer
state.

On the client, `TableEventBridge.publishAuthoritative` introduces the bootstrap
into the ordinary presentation sequence. `GdxTableViewState` replaces its
provisional projection once, clears hand-scoped visual caches and then consumes
the same `TableVisualEvent` stream as every other table role. The warming seat
therefore sees the current public board, card backs, actions, pots, timers,
pause state and later animations without receiving private cards or acting in
the current hand. Admission to play happens only at a following hand boundary.

The host registers each concurrent arrival and queues the same lifecycle
notification to the other peers under one transport lock. This keeps the
lobby roster, pending dealer seats and remote outboxes in the same order.
If a warming peer is lost permanently, the host clears its dealer reservation
and queues its cancellation before releasing that identity for a fresh join.
Each surviving peer receives the cancellation through its own ordered outbox.

### Live reconnection and confirmed departure

`NetworkLobbyGateway` keeps one logical connection per authenticated peer.
Each physical socket has its own generation. The reconnect handshake confirms
the replacement before the host makes that socket available to the game
outbox. Pending commands keep their wire IDs across the replacement, and a
valid acknowledgement still counts if EOF follows it immediately. The
client releases the reconnect worker before starting the replacement reader
so an immediate second drop can start another attempt.

GDX draws the local reconnect overlay from the lobby connection phase and
blocks game input while that phase is active. Remote seats can show a
reconnecting label or a dealer timeout. A confirmed departure removes the
remote seat and preserves the last painted positions for the remaining seats'
animation, including when several departures arrive before the next frame.
The dealer retains the departing player's financial and hand evidence for
settlement and recovery.

## Maven modules

![CoronaPoker module map](diagrams/coronapoker-module-map.png)

The editable source is
[`coronapoker-module-map.drawio`](diagrams/coronapoker-module-map.drawio).

| Module | Responsibility |
| --- | --- |
| `modules/coronapoker-core` | Rules, dealer, bots, network, persistence, security and table contracts |
| `modules/coronapoker-assets` | Images, cards, sounds, translations and bundled media |
| `modules/coronapoker-gdx` | Launcher, screens, table renderer, input, audio and desktop integration |
| `modules/coronapoker-qa` | Dependency, source ownership and distribution checks run by the normal product reactor |
| `tools/qa` | Opt-in extended protocol, recovery, security, bot and headless simulation tests |

Each code module has its own source tree. The modules are internal build units,
not separate products. A local build produces one executable for its host:

```text
target/CoronaPoker_<version>.jar
```

Release builds contain separate JARs for Windows x64, Linux x64/ARM64 and
macOS Intel/Apple Silicon. Each contains the same product code and resources,
with its own JCEF payload and LWJGL/libGDX native family. See the
[build and distribution instructions](../README.md#build-and-certify-from-source).

The optional poker-video player belongs entirely to the GDX presentation.
`PokerVideoOverlay` owns its window, input and GPU texture.
`PokerVideoRuntime` owns the JCEF browser session and loopback HTTP server.
CEF callbacks copy pixels into `PokerVideoFrameBuffer`. The render thread
uploads them. Modals pause the session. Starting a table releases the
browser and texture while retaining the playback snapshot. The player can
open a new browser session from the live table. The native CEF engine remains
initialized until process exit and serves each new browser session. Unsupported platform
payloads and disabled animation/video settings never initialize the feature.
The [video integration guide](JCEF_VIDEO_EXPERIMENT.md) records its lifecycle,
audio behavior, platform matrix and external YouTube dependencies.

The community deal style is sampled from local settings at the start of a
hand. GDX consumes covered slots and authorised reveals in the same ordered
projection for both styles. In the by-street style, covered slots stay
invisible until their reveal. The flop uses the standard flight to deal a
covered stack into the first slot. The stack flips, then the top two cards
slide together to the middle and right slots. The turn and river travel
covered from the dealer and flip after landing. The reveal
barrier releases when the motion finishes. The same projection also serves
hot join, Run It Twice and Rabbit. In either deal style, the dealer reserves
one burn card before the flop, turn and river. Rabbit cards use the unopened
street slots and appear covered when Rabbit is offered.

The root build runs the module tests and `coronapoker-qa`. The separate
`tools/qa` reactor runs only when explicitly requested for extended validation.

## Dependency rules

The allowed product dependencies are:

```text
coronapoker-gdx -> coronapoker-core
coronapoker-gdx -> coronapoker-assets
coronapoker-core -> Java and third-party engine libraries
```

The core must not import libGDX. GDX may use core contracts and services but
must not duplicate game rules. Resources contain no Java source. Architecture
tests fail the build if these rules are broken.

The repository-root `src/main/resources` directory stores shared product data.
Product Java source belongs only to the module source trees. Generated files in
`target` directories are build output and never source ownership.

## Thread ownership

The core owns its dealer, network and persistence executors. libGDX owns the
render thread. `GdxTableRenderer` and the application shell transfer visual
work to the render thread. Render code must not block on network or database
operations. Core code must not read or mutate GDX actors.

## Historical implementation

Earlier implementations remain available in Git history for behavioral
comparison. They are not part of the active source tree, Maven reactor,
distribution or runtime. Behavior still being matched must be expressed as a
core or GDX scenario so it remains executable in the current product.

</div>
