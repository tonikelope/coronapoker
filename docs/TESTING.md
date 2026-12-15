<div align="justify">

# Testing and certification

CoronaPoker separates code verification from gameplay certification. Use this
page to choose and run a check. Use [Adding test scenarios](ADDING_TEST_SCENARIOS.md)
only when extending the scenario catalogue.

## Localization

The product suite checks that every selectable language loads from the
packaged UTF-8 properties and that all catalogs share the same keys.
It also checks that the regional catalogs preserve the placeholders and
compile with Java's `MessageFormat`, including the choices for blind intervals.

When editing a catalog under `src/main/resources/i18n`, keep the placeholder
indices, markup and escaped line breaks. For Japanese and Simplified Chinese,
check coverage against the corresponding bundled font subset. The Tamil
font and its cluster table are generated together so the table can render
vowel signs in their display order. The Noto-derived font assets and their
SIL Open Font Licenses are in `modules/coronapoker-gdx/src/main/resources/fonts`.
Run `qa.cmd test` to validate the catalogs and build the application.

## Start here

Run commands from the repository root.

| Goal | Command | What it runs |
|---|---|---|
| Build a runnable JAR without tests | `.\qa.cmd build` | Clean product package with tests skipped |
| Run the normal code gate | `.\qa.cmd test` | Clean product build plus product and architecture tests |
| Run the broader regression suite | `.\qa.cmd extended` | `test`, then `qa-all` in `tools/qa` |
| Check the critical gameplay subset | `.\qa.cmd scenarios quick` | Selected GDX scenarios once with short internal loads |
| Run the complete gameplay catalogue once | `.\qa.cmd scenarios fast` | Every mapped GDX scenario method once with short internal loads |
| Run the normal release gate | `.\qa.cmd all balanced` | Product tests, extended QA and every scenario once with deeper internal loads |
| Run the deepest behavioural gate | `.\qa.cmd all stress` | Product tests, extended QA and five complete scenario passes |
| Show the executable scenario catalogue | `.\qa.cmd list` | Names and exact mapped JUnit methods, without compiling or running them |

Running `.\qa.cmd` without arguments is identical to `.\qa.cmd test`.
Scenarios never start implicitly. `build` deliberately skips tests and is not a
verified build.

Useful focused commands:

```powershell
# Rebuild and run the normal code gate.
.\qa.cmd test

# Run one scenario key and every test method mapped to it.
.\qa.cmd scenarios fast -Scenario spectator-rebuy-cycle

# Replay that selection from a recorded base seed.
.\qa.cmd scenarios fast -Scenario spectator-rebuy-cycle -Seed 42

# Add bot regressions and statistical matchups with qa-bots.
.\qa.cmd extended -IncludeBots

# Show all public options without running anything.
.\qa.cmd -Help
```

![CoronaPoker testing and certification flow](diagrams/testing-certification-flow.png)

## Component checks outside the scenario schedule

Run these commands from the repository root for a rendering release without
gameplay scenarios. Stop if a command fails. The first step also installs this
checkout's modules into the local Maven cache. Reuse that cache in step two.

```powershell
.\qa.cmd extended
mvn -f modules/pom.xml -pl coronapoker-gdx -Pqa-gpu test
mvn -f coronaupdater/pom.xml test
node --test tools/qa/poker-video-player.test.mjs tools/qa/poker-stats-zoom.test.mjs
```

The last command needs Node.js with the built-in test runner. It checks the
video player and statistics viewer. Keep the results for each command.
The central `qa.cmd` summary covers only the stages started by that invocation.
For release packages, verify the [platform JARs](../tools/build/build-platform-jars.ps1)
and the [Windows installer](../packaging/windows/README.md#release-integration)
against the same revision.

For a Maven-only workflow, replace the first command with `mvn clean install`
and then `mvn -f tools/qa/pom.xml -Pqa-all test`. A standalone product
`package` or `verify` builds the JAR but leaves previously installed dependencies
in place. Reinstall after changing shared code or switching branches.

## Requirements and generated state

- Windows with `powershell.exe`. The checked-in `.cmd` launchers use Windows
  PowerShell with `-NoProfile` and a process-local execution-policy bypass.
- JDK 17 or newer and Maven 3 or newer. A JRE is insufficient.
- Network access on the first build unless the ignored checkout-local
  `.m2/repository` cache already contains every dependency.
- Permission to start child JVMs and bind loopback ports for scenarios.
- Writable `.m2` and `target` directories with enough free space for the fat
  JAR, test homes, reports and logs.

The public runners search for `mvnw.cmd`, Maven on `PATH`, and then the standard
Apache NetBeans Maven installation. The root `qa.cmd` launcher prints the Maven and Java
versions before building or testing. Help and catalogue listings exit before
Maven discovery. Maven still honours its normal `settings.xml`
for mirrors, proxies and credentials.

Tests do not depend on the user's game configuration, MOD, database or language.
Temporary game homes stay below ignored build output.

## What `qa.cmd` runs

`qa.cmd` is the recommended entry point. It validates arguments, uses the
checkout-local Maven cache, stops at the first failed stage, preserves the exit
code and writes a central summary.

| Action | Product build and tests | Extended QA | GDX scenarios | Runnable JAR |
|---|---:|---:|---:|---:|
| `build` | Build only, tests skipped | No | No | Yes |
| `test` | Yes | No | No | Yes |
| `extended` | Yes | Yes | No | Yes |
| `scenarios <mode>` | Scenario clean compilation only | No | Yes | No new distribution build |
| `all <mode>` | Yes | Yes | Yes | Yes |
| `list` | No | No | Catalogue only | No |

`test`, `extended` and `all` clean-build and install the current product
modules. The extended stage then runs `tools/qa` with profile `qa-all`, so it
cannot silently test an older locally installed CoronaPoker artifact.

`scenarios` and `all` delegate to the same certifier. Before the schedule, the
certifier clean-compiles the GDX scenario reactor with tests skipped. It then
starts every mapped test method in its own Maven process and fresh JVM.
Both actions default to `balanced` when no mode is supplied. The lower-level
`certify.cmd` entry point has the same default.

The central result is written to
`target/qa/<timestamp>-<action>[-<mode>]/summary.txt` and `summary.json`.
Detailed scenario evidence is stored separately below `target/certification/`.
The `zero-trust-consensus` and `zero-trust-fatal-routes` categories form the
fatal-security matrix: receipt divergence (including admitted and warming hot
join), pre-settlement cryptographic abort, local security lockdown and
authenticated next-hand boundary rejection. These scenarios validate alert
ordering, explicit acknowledgement, process liveness before acknowledgement,
evidence parity across SQLite/file/debug, final `FAILURE` classification and
the phase-specific open/closed SQL hand state.

The process-loss matrix is deliberately bidirectional. `abrupt-exit` proves
that the authoritative host can recover from definitive client loss, while
`host-abrupt-exit` kills the host JVM during both active play and a warming hot
join. Every surviving client must receive one terminal table failure, agree on
the last conserved ledger and close as `FAILURE`. A dead authority can never
leave a renderer or dealer waiting indefinitely.

### Versioned local builds

`.\qa.cmd build -IncrementVersion` increments the two-component version before
building. The right component is bounded at 99, so `25.99` becomes `26.0`.
The option is accepted only by `build`. If compilation fails, the version edits
remain visible for explicit review.

## The four validation layers

| Layer | Coverage | Public entry point |
|---|---|---|
| Product tests | Rules, networking, storage, security, GDX contracts and architecture | `.\qa.cmd test` |
| Extended QA | Large replayable regressions kept outside the product reactor | `.\qa.cmd extended` |
| Headless campaigns | Seeded high-volume protocol, fault and domain simulations | `.\tools\qa\headless-sim.cmd` |
| GDX certification | Complete game behaviour, including real sockets and separate processes where required | `.\qa.cmd scenarios <mode>` |

The layers are complementary. Headless campaigns do not run a complete GDX
table lifecycle. Scenario certification does not silently run product or
extended tests. Use `all` for product tests, extended QA and gameplay scenarios.
Run headless campaigns, GPU tests, updater tests and Node.js checks separately.

## GDX scenario certification

`GdxScenarioContract.CERTIFICATION_SCENARIOS` is the only executable catalogue.
`tools/qa/run-certification.ps1` reads that Java map and controls execution
policy only. There is no separate Swing, fast, balanced or stress catalogue.

The easiest entry point is:

```powershell
.\qa.cmd scenarios balanced
```

The lower-level entry point exposes schedule overrides and continuation:

```powershell
.\tools\qa\certify.cmd -Mode balanced
```

### Inspect the schedule without playing a hand

| Selection | Scenario keys | Mapped methods per pass |
|---|---:|---:|
| Full catalogue | 48 | 148 |
| Quick subset | 12 | 40 |

Each line in the listing represents one mapped method. A key can span several
methods or backends. Listing does not compile the reactor, start a table or
multiply the results by the number of passes.

```powershell
.\qa.cmd list
.\tools\qa\certify.cmd -Mode quick -ListOnly
.\tools\qa\certify.cmd -Scenario wan-congestion -ListOnly
```

### Mode defaults

| Mode | Catalogue | Complete passes | Normal soak hands | Heads-up hands | Full mixed hands | Full human hands | Intended use |
|---|---|---:|---:|---:|---:|---:|---|
| `quick` | Critical subset | 1 | 5 | 5 | 1 | 1 | Short behavioural iteration |
| `fast` | Complete | 1 | 5 | 5 | 1 | 1 | Complete breadth with minimum depth |
| `balanced` | Complete | 1 | 20 | 20 | 3 | 1 | Normal release certification |
| `stress` | Complete | 5 | 50 | 50 | 10 | 3 | Scheduling, recovery, concurrency and adversarial work |

A **complete pass** is one outer execution of every scheduled mapped test
method. `stress` repeats that complete schedule five times. `fast` and
`balanced` both execute it once.

The four hand-depth columns are not extra catalogue repetitions. They are
budgets consumed only by scenario methods that implement those topologies:

- `Normal soak` controls the long normal-table soak.
- `Heads-up` controls the normal two-player topology.
- `Full mixed` controls the full table with humans and bots.
- `Full human` controls the full-human topology.

Most scenario methods ignore those properties and run their own fixed semantic
flow. Therefore `balanced` is deeper than `fast` without rerunning all mapped
methods a second time. `quick` is the only mode that filters the catalogue.
Supplying `-Scenario` explicitly selects that key even in `quick`.
A targeted key still inherits the selected mode's pass count and relevant
depths, so `-Mode stress -Scenario normal` repeats its mapped methods five times.

### Scenario and schedule options

| Option | Accepted by | Meaning |
|---|---|---|
| `-Scenario <name>` | `qa.cmd`, `certify.cmd` | Select one scenario key and every method mapped to it |
| `-Seed <long>` | Both | Reuse the base seed instead of generating one |
| `-RandomConditionHands <1..1000>` | Both | Initial budget for chance-gated scenarios |
| `-IndeterminateRetries <0..10>` | Both | Retries that double the chance-gated budget |
| `-VerboseScenarios` | `qa.cmd` | Stream scenario Maven output while retaining logs |
| `-VerboseOutput` | `certify.cmd` | Lower-level spelling of the same behaviour |
| `-ScenarioRepeats <1..10>` | `certify.cmd` only | Override the number of complete schedule passes |
| `-SoakHands <5..1000>` | `certify.cmd` only | Override normal soak and sustained WAN unless overridden separately |
| `-WanSoakHands <2..1000>` | Both commands | Override sustained WAN depth per backend |
| `-WanExtremeHands <2..1000>` | Both commands | Override extreme WAN depth per backend |
| `-StartAtScenario <name>` | `certify.cmd` only | Continue the complete schedule at the first method of that key |
| `-StartAtRepeat <1..10>` | `certify.cmd` only | Select the outer pass used with `-StartAtScenario` |
| `-ListOnly` | `certify.cmd` only | Print the catalogue selected by `-Mode` and `-Scenario` |

`qa.cmd list` always prints the complete catalogue. By contrast,
`certify.cmd -Mode quick -ListOnly` prints only the quick subset.

Examples:

```powershell
# One scenario key, including every method registered under it.
.\tools\qa\certify.cmd -Mode fast -Scenario spectator-rebuy-cycle

# One complete balanced pass with a known base seed.
.\tools\qa\certify.cmd -Mode balanced -Seed 42

# Deliberately repeat the balanced schedule twice.
.\tools\qa\certify.cmd -Mode balanced -ScenarioRepeats 2 -Seed 42

# Increase only the normal-soak scenario to 80 hands.
.\tools\qa\certify.cmd -Mode balanced -SoakHands 80 -Seed 42
```

### Seeds and replay

When no seed is supplied, the runner generates and prints a fresh base seed.
Each scheduled method receives a deterministic derived seed. The report stores
both values. Keep the revision and the full command with the reports. For
example, after a failure in stress pass three, use `-StartAtRepeat 3` and
`-StartAtScenario` with the original base seed and schedule. A new targeted
run starts at pass one.

The seed controls cards, seating, bot choices, automated straddles, recovery
seating and observable cinematic selection. Keys, proofs, nonces, IVs and other
security entropy remain cryptographically random and may differ on replay.
They do not change the functional scenario path.

On failure, first replay the same scenario key with the recorded base seed.
Use the same revision, mode, pass number and overrides. Filtering by key
preserves the full catalogue ordinal. In a repeated schedule each pass has
its own ordinal range. The following example replays a first-pass failure.

```powershell
.\qa.cmd scenarios fast -Scenario spectator-rebuy-cycle -Seed 42
```

After correcting a functional defect, validate the affected key twice before
continuing the original schedule:

1. Double the failed mode's hand depth for that scenario and replay the exact
   failing base seed.
2. Keep the doubled depth and run the same key with one newly generated seed.
3. Restore the mode's normal depth and continue the original schedule from the
   next pending key with its original mode, base seed and overrides.

Restart the complete schedule instead of continuing when the defect can
invalidate earlier evidence, including shared harness state, common protocol or
scheduling code, or seed derivation. An isolated game-path defect does not make
unrelated preceding scenarios invalid.

### Continuing an interrupted schedule

Continuation is available only through `certify.cmd`, only for the complete
catalogue, and cannot be combined with `-Scenario`. Reuse the original mode,
base seed, `-ScenarioRepeats` and every explicit depth override. The seed is
mandatory. For example, to continue stress pass three at
`reconnect-every-street`:

```powershell
.\tools\qa\certify.cmd -Mode stress `
  -StartAtScenario reconnect-every-street -StartAtRepeat 3 -Seed 42
```

Continuation starts at the first mapped method for that scenario key. If an
earlier method under the same key had already passed, it runs again. Derived
seeds keep their original full-schedule ordinals.

A continuation report is not a standalone certificate. Keep it with the
preceding partial report. Restart the complete required mode after changes to
shared protocol, scheduling, seed derivation or harness semantics.

### Chance-gated scenarios

Some checks require a legitimate random state before they can assert a result.
Exhausting that initial hand budget is `INDETERMINATE`, not a functional defect.

The default initial budget is 20 hands and the default retry count is 2. Every
retry restarts the same deterministic sequence with twice the previous budget.
A later success is `PASS` but reports its `IndeterminateAttempts`. Final
exhaustion stops certification as `INDETERMINATE`.

```powershell
.\qa.cmd scenarios fast -Scenario iwtsth -Seed 42 `
  -RandomConditionHands 80 -IndeterminateRetries 3
```

## Product and extended tests

The normal product gate is:

```powershell
mvn clean verify
```

It covers `coronapoker-core`, `coronapoker-gdx` and the architecture module.
The product gate excludes tests tagged `certification`. Use the scenario
certifier for the gameplay catalogue and `qa-gpu` for the separate GPU checks.

Focused product test:

```powershell
mvn -f modules/pom.xml -pl coronapoker-gdx -am test `
  '-Dtest=GdxScenarioContractTest' `
  '-Dsurefire.failIfNoSpecifiedTests=false'
```

Extended QA is opt-in. The recommended direct reactor commands are:

```powershell
# Product gate plus fast deterministic extended QA.
mvn -f tools/reactor/pom.xml verify

# Fast and slow replayable QA excluding bot campaigns.
mvn -f tools/reactor/pom.xml verify -P qa-all

# Slow tests excluding the bot-campaign tag.
mvn -f tools/reactor/pom.xml verify -P qa-heavy

# Focused cryptographic or real-socket slow lanes.
mvn -f tools/reactor/pom.xml verify -P qa-crypto
mvn -f tools/reactor/pom.xml verify -P qa-network

# Deterministic bot regressions and statistical bot quality.
mvn -f tools/reactor/pom.xml verify -P qa-bots

# Seeded protocol simulations or the broad non-visual integrity lane.
mvn -f tools/reactor/pom.xml verify -P qa-protocol-sim
mvn -f tools/reactor/pom.xml verify -P qa-headless-all
```

| Profile | Selection |
|---|---|
| default or `qa-fast` | Deterministic tests not tagged `slow` |
| `qa-heavy` | Slow tests excluding `bot-campaign` |
| `qa-crypto` | Slow cryptographic tests only |
| `qa-network` | Slow real-socket stall integration only |
| `qa-protocol-sim` | Seeded protocol and lifecycle campaigns |
| `qa-headless-all` | All non-visual integrity checks except bot quality and the environment-specific ACL smoke |
| `qa-all` | Fast and slow replayable QA excluding `bot-campaign` |
| `qa-bots` | Bot and simulator regressions, statistical matchups, evaluator parity and bot game-flow smoke |
| `qa-bot-quality` | Extended HARD campaign for all profiles and table sizes from 2 to 10 |

`.\qa.cmd extended -IncludeBots` and `.\qa.cmd all -IncludeBots` add
`qa-bots`. The longer `qa-bot-quality` campaign has its own profile and
requires a separate invocation. See the [bot guide](BOTS.md) for the
different statistical checks.

The focused profiles overlap with the aggregate lanes. Do not run `qa-fast`
immediately before `qa-all` unless the duplicated work is intentional.
Run the extended HARD profile campaign with
`mvn -f tools/reactor/pom.xml verify -P qa-bot-quality`.
Each profile plays 1,008 independent sessions of 60 hands per seed against
five TAG opponents. The production profile mix is also tested at each table
size from 2 to 10, with 480 to 504 sessions per seed. Each profile also plays
600 sessions per seed at ten seats. A separate three-handed STATION gate
checks results and style. All campaigns rotate seats and stack sizes. The gate requires a positive mean on each seed and a
positive pooled 95% lower bound computed across sessions. Run this lane before
accepting changes that may affect the quality of a HARD profile.

The `bot-regression` tag selects the deterministic checks in `qa-bots`,
including `BotDecisionAuditTest`, `BotPotOddsTest`, `AlbertaEvaluatorAdapterTest`,
`SimulatorRulesTest` and `FixedStrategyBotTest`. The `bot-campaign` tag
keeps longer bot checks out of the aggregate QA lanes. Check the Surefire
summary for the classes and counts that ran.

## Headless campaigns

The headless runner exercises production protocol and domain components at
configurable volume without a complete GDX table:

```powershell
.\tools\qa\headless-sim.cmd `
  -Hands 5000 -Faults 5000 -BotHands 100 -Seed 42
```

`-AllNonVisual` selects every automated non-visual integrity check except bot
quality and the environment-specific ACL smoke. By default the runner builds
the current product first. `-SkipGameBuild` is safe only when compatible current
artifacts are already installed in the checkout-local Maven cache.

Use `.\tools\qa\headless-sim.cmd -Help` for exact ranges and defaults.

The `wan-congestion` scenario also runs complete ten-player encrypted games
through the renderer-neutral table API with `java.awt.headless=true`, as well
as the independent GDX process scenarios. Both paths keep delay, jitter and
bandwidth limits active on all nine client links for the entire game. In
`balanced`, each path completes 5 hands at 650 ms RTT with 90 ms one-way
jitter and 128 KiB/s per direction, plus 2 hands at 6 s RTT with 750 ms
one-way jitter and 8 KiB/s. Every hand must have ten matching verification
hashes and persisted balance snapshots, and all players must finish with
identical balances and conserved capital. A gameplay progress watchdog
detects stalls without imposing a maximum total game duration.

| Mode | Sustained WAN hands per backend | Extreme WAN hands per backend |
|---|---|---|
| `quick` | 5 | 2 |
| `fast` | 5 | 2 |
| `balanced` | 5 | 2 |
| `stress` | 50 | 3 |

WAN depth is independent of the ordinary topology soak. `quick` and `fast`
use the same 5 sustained and 2 extreme hands per backend when selected.
`stress` keeps 50 sustained and 3 extreme hands per backend in each of its
five passes. All modes keep identical network severity and validation.
Use `-WanSoakHands` and `-WanExtremeHands` (2..1000) with `qa.cmd` or
`certify.cmd` to override these depths. An explicit legacy `-SoakHands`
also overrides sustained WAN unless `-WanSoakHands` is supplied.

The full pre-release campaign used 20 sustained and 3 extreme hands on
both backends before this calibration. To reproduce that depth:

```powershell
.\tools\qa\certify.cmd -Mode balanced -WanSoakHands 20 -WanExtremeHands 3 -Seed 42
```

Scenario sources follow their declared Java package directories. This also
lets incremental compilation find the existing class outputs between cases.

The WAN regressions exercise the production transport and cryptographic gates.
Connection notices (`TIMEOUT` and `TELEMETRY`) use an authenticated bounded
latest-value sender and do not occupy the critical confirmed FIFO. Critical
commands retain their mandatory ACKs. Receiver acceptance remains serialized,
while PING, CONF and accepted-frame ACK writes run outside the global transport
monitor. The three-peer TCP regression holds one ACK writer and verifies that
another peer can confirm independently without releasing the first operation.

Native reply waits distinguish inactivity from inbound byte progress and keep
finite absolute caps. Large outgoing proofs receive transfer grace because an
ACK can only follow complete frame reception. Tests also cover silent peers,
continuous trickles that cannot extend the hard cap, delayed initial positions,
delayed recovery data, cancellation without duplicate writes, and persistence
of evidence when an abort precedes the initial hand hash. Valid connection
notices arriving after a player departs are ignored after authenticating
their source and validating their payload, without changing expulsion authority.

## Choosing the right gate

| Change | Minimum useful validation |
|---|---|
| Local calculation, codec or parser | Focused regression, then `.\qa.cmd test` |
| GDX layout or cosmetic presentation | Focused contract tests plus manual visual review |
| Shared rules or table lifecycle | `.\qa.cmd extended`, affected scenario, then `balanced` when release-bound |
| Socket, reconnect, crash or recovery | Extended QA plus affected multiprocess scenario, then `balanced` |
| Crypto or signed protocol | Product gate, `qa-crypto`, headless campaign and affected scenarios |
| Race, watchdog or scheduling semantics | Exact failing seed, complete `fast`, then fresh-seed `stress` |
| Bot decision or evaluator change | Product gate plus `qa-bots`. Run `qa-fast` for deterministic feedback during iteration. |
| Documentation only | Link, formatting and documentation contract checks |
| Normal release | `.\qa.cmd all balanced` |
| Release without gameplay scenarios | `.\qa.cmd extended`, affected component checks and release artifact verification |

Automated checks cover rules, conservation, protocol agreement, persistence,
recovery, input and socket or process lifecycles. GPU tests compare selected
pixels and geometry. Review visual quality, frame pacing, physical audio,
real Internet connections and platform-specific display modes separately.

### Network lifecycle coverage

Choose scenarios by the failure they can detect. Keep the assertions about
the outcome alongside the code that introduces the disruption.

| Scenario | What it checks |
|---|---|
| A socket drops again during reconnect | A second replacement starts. Queued traffic in both directions is applied once. |
| A warming client closes immediately after its final ACK | The host retires the seat and discards that client's stale readiness frames. The table keeps accepting commands from other players. |
| Two players enter in the same hand, one leaves and one reconnects | The remaining newcomer becomes playable. The survivors finish with the same ledger and conserve the total buy-ins. |
| Two identities repeatedly enter and leave together | All peers agree on the circular seat order and cryptographic ring. Reentry preserves each identity's stack, buy-ins and rebuy count. |
| A warming process crashes and returns with the same identity | The host retires the old reservation, admits the replacement and closes with the same balances as the surviving peers. |
| Active peers drop permanently during a hand | The host and survivors agree on one MISDEAL, refund the hand and report the same durable balances. |

Compare per-player ledger rows and total cents. A test that checks only the
sum can miss a transfer to the wrong seat. Extend a scenario when the same
disruption already reaches the affected code. Add a new scenario when the
existing one cannot observe the failure or enforce its ordering.

## Reading results

Every public runner returns zero only when all requested work passes.
`qa.cmd` and the certifier stop on the first failed stage or scenario method.

For Maven, compare test totals, the build result and the process exit code.
Inspect `target/surefire-reports/TEST-*.xml` under each module for actual
discovery. Check that the selected class or method ran, especially when using
`-Dsurefire.failIfNoSpecifiedTests=false` across modules. Integration tests intentionally emit extensive informational logs.
Negative tests can also emit warnings while successfully proving rejection.

The certifier prints its mode, base seed, scheduled method count, complete-pass
count and internal depths. Each result resembles:

```text
[12/<scheduled>] r1 scenario-name -> package.TestClass#method
  PASS (12.345 s)
```

Detailed rows and logs are written to
`target/certification/<timestamp>-<mode>/summary.csv`, `summary.json` and
per-method log files. Preserve those files and the base seed for diagnosis.

When a restricted Windows sandbox causes many unrelated tests to fail with
`AccessDeniedException` while creating temporary preferences or identities,
rerun the unchanged command in a normal approved PowerShell environment. Do not
classify a genuine isolated failure as environmental without evidence.

## Cleanup

- `.m2/repository` is the ignored checkout-local dependency cache.
- Module `target` directories contain compiled classes and Surefire reports.
- Root `target` contains the runnable JAR and central QA reports.
- `tools/qa/target` contains extended QA output and isolated test homes.

Archive reports before another clean build. The product clean phase also
removes older and trial JARs matching `CoronaPoker-*.jar` or `CoronaPoker_*.jar`
in the distribution directory. It preserves the current version's canonical
JAR until the new archive is ready. Keep any trials you need outside that
directory. Preserve `target/mod` and the Maven and installer tool caches.

## Poker-video integration checks

The video overlay has its own regression suite outside the gameplay scenario
schedule.

```powershell
mvn -f modules/pom.xml -pl coronapoker-gdx -am `
  '-Dtest=PokerVideoFavoritesTest,PokerVideoDocumentLoadTest,PokerVideoRuntimeSessionTest,PokerVideoSearchTest,PokerVideoPlatformSupportTest,GdxPortableNativePackagingTest,GdxAppearanceOptionsTest,GdxSettingsContractTest,GdxSettingsTooltipsTest,GdxGameTextTest' `
  '-Dsurefire.failIfNoSpecifiedTests=false' test
mvn -f coronaupdater/pom.xml test
node --test tools/qa/poker-video-player.test.mjs
```

These cover search extraction, shuffling, bounded/timeout HTTP reception,
in-memory page delivery, navigation rules, lifecycle flags, platform detection, native
packaging and settings. They do not exercise a real YouTube renderer or prove
speaker output. Native verification must separately check a cold muted open,
muted/audible rapid video changes, modal pause/resume, minimized reopening and
table release and reopening, comparing the real media mute state with the
native control. Check that the opacity slider preserves its value across a
reopen and that a translucent player blocks hover and clicks on the table
underneath it. The covered controls should react again as soon as they are
uncovered. The [integration guide](JCEF_VIDEO_EXPERIMENT.md) describes the expected
behavior and remaining platform limitations.

The Node suite executes the shipped player script with deterministic timers and
a controlled YouTube/CEF bridge. It covers stalled startup, finite recovery,
buffering, inactive modals, voluntary pause, embedding errors and rapid audio
changes. It needs no live service and produces no audio. For live JCEF checks,
launch the test JVM with `-Dcoronapoker.video.silentOutput=true`. This suppresses
Chromium output while preserving observable API/media mute and native controls.
Keep any game-music fixture at zero volume too. Do not change system or user
volume settings for automated checks.

At release time, `tools/build/build-platform-jars.ps1` also opens every final
archive and verifies its JCEF payload and libGDX/LWJGL native family. Linux/macOS
archive validation on Windows is not a graphical test on those systems.

When a feature adds a Java module dependency, also verify the self-update path
using the private runtime from an earlier installed release. A fresh installer
only validates its newly built runtime. The 27.18 video hotfix was checked with
the installed Java 25.0.4.1 image lacking `jdk.httpserver`, including real JCEF
startup, native mute controls and session transitions.

## Table rendering and audio checks

The opt-in real GPU checks run with a fresh JVM per class because libGDX owns
process-wide GLFW callbacks and native state. After running `qa.cmd test` or
`qa.cmd extended`, run the profile on a machine with a working graphics driver.

```powershell
mvn -f modules/pom.xml -pl coronapoker-gdx -Pqa-gpu test
```

The `qa-gpu` profile selects certification tests matching `**/*Gpu*Test.java`.
Each class runs in its own JVM. Check the Surefire summary for the classes
that ran. Ordinary product tests and gameplay certification leave this profile
off.

| GPU test | Coverage |
|---|---|
| `GdxCardSmaaGpuCertificationTest` | Edge pixels, artwork filtering and tilted card alignment |
| `GdxChipOcclusionGpuTest` | Depth ordering for chip stacks and chip flights |
| `GdxCommunityTurn2DGpuTest` | Both flip directions and the final footprint of community cards |
| `GdxFinalSummaryNoticeGpuTest` | Avatars and modal server notices at the end of a game |
| `GdxFrontendSettingsGpuTest` | Settings input in the menu and lobby, and image viewer focus |
| `GdxHoleCardOverlapGpuTest` | Overlap, dimming, first-frame camera motion and resource reuse from either view |
| `GdxModalBackdropPixelGpuTest` | Physical coordinates for cached and nested backdrop blur |
| `GdxPerspectivePocketGpuTest` | Private peek, covered cards and auto-call input |
| `GdxRebuyAmountGpuTest` | Rebuy input and countdown presentation |
| `GdxRetiredTableShutdownGpuTest` | Shutdown while a table is awaiting audio handoff |
| `GdxScreenshotPreviewGpuTest` | Physical preview size and adjacent texture reuse |
| `GdxScreenshotReadbackGpuTest` | Captured frame identity and changes in capture size |
| `GdxShuffleDeckWarmupGpuTest` | Opening chip stacks, card backs and uploaded deck reuse |
| `GdxShuffleDepthGpuTest` | Colour samples and depth writes during the full shuffle |
| `GdxTableOpeningRecoveryGpuTest` | Scene disposal after a failed or cancelled table opening |

For a camera change, start a fresh table in each view. Compare the first
switch with later switches, with MSAA enabled and disabled. Measure the first
frame, the longest frame interval and the full transition separately. Check
loading time too. The resource reuse test makes no hardware timing assertions.

`GdxCommunityStreetDealTest` checks the flop stack, the flight and flip
timing, and the animation durations against the dealer barrier.
`GdxCardDealClearanceTest` checks 3D card clearance, touchdown and glide, and
`GdxChipContactsTest` checks physical chip contacts without a graphics context.
`GdxProductionStateAuthorityTest` checks the ordered table projection,
hand-boundary settings, Run It Twice, Rabbit and hot-join cutover. These
tests run without a graphics context.

For last-hand audio, `GdxTableHostMaintenanceWiringTest` checks confirmation,
cancellation and clearing the flag, with a recording sound stub to catch either
generic switch cue. `GdxSoundFeedbackTest` checks the dedicated cues against
the actual state transitions. Listening in a multiplayer table still requires
a manual audio check.

## Extending the scenario catalogue

Do not infer the authoring workflow from the runner. The separate
[Adding test scenarios](ADDING_TEST_SCENARIOS.md) guide explains layer choice,
semantic gates, registration, process isolation, replay and the definition of
done.

</div>
