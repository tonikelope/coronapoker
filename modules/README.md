<div align="justify">

# CoronaPoker product modules

This directory contains the Maven reactor for the CoronaPoker desktop
application. The modules provide compile-time boundaries inside one product.
The public build output is a single runnable JAR.

## Source ownership

- `coronapoker-core` owns poker rules, hand progression, bots, networking,
  persistence, security and renderer-neutral presentation contracts.
- `coronapoker-assets` packages the resources stored in
  `../src/main/resources`. Installable MOD packs remain external to the
  official JAR.
- `coronapoker-gdx` owns the desktop launcher, screens, table renderer, input,
  audio and operating-system integration.
- `coronapoker-qa` verifies dependency direction, source ownership and product
  distribution rules.

Each code module has its own `src/main/java` tree. This is stronger than using
packages inside one source tree: Maven allows GDX to depend on the core while
preventing the core from importing GDX. Product Java sources do not live in the
repository-root `src/main/java` directory.

Shared resources deliberately remain under `../src/main/resources`. They are
product data, not a second Java source tree.

## Build

From the repository root:

```powershell
.\qa.cmd test
```

This discovers Maven, verifies the Maven/JDK versions, performs a clean product
build and runs the normal product and architecture tests. Use
`.\qa.cmd extended` to add the fast and slow `qa-all` regressions. Use
`.\qa.cmd build` only when a quick package with tests deliberately skipped is
wanted. The explicit prerequisites, discovery order and lower-level Maven
equivalents are documented in the [testing guide](../docs/TESTING.md). No NetBeans installation is
required.

When Maven is already on `PATH`, `mvn clean verify` is the lower-level product
gate. The tracked `.mvn/maven.config` uses the ignored checkout-local
`.m2/repository`, so commands launched from the repository root do not depend
on the user's global Maven cache.

The reactor publishes the runnable application to the repository's product
artifact directory:

```text
target/CoronaPoker_<version>.jar
```

The assets module packages the root `coronaupdater.jar` and its translations.
The root location also serves clients through 28.29. The standalone updater
compiles the same download and localization sources as the core module.
Module-local `target` directories contain intermediate Maven output.

## Validation

The `coronapoker-qa` module checks the architecture during the normal product
build. The extended suite under `tools/qa` adds opt-in protocol, recovery,
security and simulation tests. GDX behavioural certification is executed from
the scenario contract in `coronapoker-gdx`. See the [testing guide](../docs/TESTING.md) for
execution and the [scenario guide](../docs/ADDING_TEST_SCENARIOS.md) for authoring.

A successful automated build does not validate visual fidelity, audio quality
or frame pacing. Those release checks require a manual run on the supported
display configurations.

</div>
