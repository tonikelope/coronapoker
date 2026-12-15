package com.tonikelope.coronapoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Prevents the standalone QA module from silently testing a stale game artifact.
 */
class QaBaselineWiringTest {

    @Test
    void projectQaAndReactorVersionsStayAligned() throws IOException {
        Path root = locateRoot();
        String gameVersion = projectVersion(root.resolve("pom.xml"), "coronapoker");
        String modulesVersion = projectVersion(root.resolve("modules/pom.xml"), "coronapoker-modules");
        String qaVersion = projectVersion(root.resolve("tools/qa/pom.xml"), "coronapoker-modules");
        String reactorVersion = projectVersion(root.resolve("tools/reactor/pom.xml"), "coronapoker-qa-reactor");
        String qaPom = Files.readString(root.resolve("tools/qa/pom.xml"));
        String modulesPom = Files.readString(root.resolve("modules/pom.xml"));

        assertEquals(gameVersion, modulesVersion);
        assertEquals(gameVersion, qaVersion);
        assertEquals(gameVersion, reactorVersion);
        assertTrue(modulesPom.contains("<coronapoker.version>" + gameVersion + "</coronapoker.version>"));
        assertTrue(qaPom.contains("<artifactId>coronapoker-core</artifactId>"));
        assertTrue(qaPom.contains("<artifactId>coronapoker-gdx</artifactId>"));
    }

    @Test
    void localBuildUsesCurrentReactorAndFailsOnZeroTests() throws IOException {
        Path root = locateRoot();
        String gamePom = Files.readString(root.resolve("pom.xml"));
        String modulesPom = Files.readString(root.resolve("modules/pom.xml"));
        String qaPom = Files.readString(root.resolve("tools/qa/pom.xml"));
        String updaterPom = Files.readString(root.resolve("coronaupdater/pom.xml"));
        String readme = Files.readString(root.resolve("README.md"));
        String identitySpec = Files.readString(root.resolve("docs/ec-identity-spec.md"));
        String mavenConfig = Files.readString(root.resolve(".mvn/maven.config"));

        assertTrue(gamePom.contains("<module>modules</module>"),
                "The root build must delegate to the product module reactor");
        assertTrue(modulesPom.contains("<maven.compiler.release>17</maven.compiler.release>"),
                "Product modules must compile against the Java 17 API baseline");
        assertTrue(qaPom.contains("<maven.compiler.release>17</maven.compiler.release>"),
                "QA must compile against the Java 17 API baseline");
        assertTrue(updaterPom.contains("<maven.compiler.release>17</maven.compiler.release>"),
                "The updater must compile against the Java 17 API baseline");
        assertTrue(readme.contains("JDK 17 or newer for both building and running"),
                "README must publish the Java 17 build and runtime requirement");
        assertTrue(identitySpec.contains("supported JDK 17+ runtime"),
                "The public identity specification must match the supported runtime");
        assertTrue(qaPom.contains("<failIfNoTests>true</failIfNoTests>"),
                "Surefire must fail when no tests are discovered");
        assertTrue(qaPom.contains("<runOrder>alphabetical</runOrder>"),
                "Surefire must use a deterministic order without persistent timing files");
        assertTrue(mavenConfig.contains("--no-transfer-progress"),
                "The checkout must be a Maven project root with quiet, reproducible output");
        assertTrue(mavenConfig.contains("-Dmaven.repo.local=.m2/repository"),
                "Maven must use the ignored checkout-local cache on every machine");
    }

    @Test
    void publicReactorCommandsReachThePackagedGameLifecycle() throws IOException {
        Path root = locateRoot();
        List<Path> publicInstructions = List.of(
                root.resolve("docs/TESTING.md"),
                root.resolve("docs/BOTS.md"),
                root.resolve("tools/reactor/pom.xml"),
                root.resolve("tools/qa/src/test/java/com/tonikelope/coronapoker/bot/harness/README.md"),
                root.resolve("tools/qa/src/test/java/com/tonikelope/coronapoker/protocolsim/README.md"),
                root.resolve("tools/qa/src/test/java/com/tonikelope/coronapoker/smoke/README.md"));

        for (Path instruction : publicInstructions) {
            for (String line : Files.readAllLines(instruction)) {
                String command = line.trim();
                if (command.startsWith("mvn ") && command.contains("tools/reactor/pom.xml")) {
                    assertTrue(command.matches(".*\\b(?:verify|install)\\b.*"),
                            "reactor command stops before the game JAR exists in "
                            + instruction + ": " + command);
                    assertTrue(!command.matches(".*\\b(?:test|test-compile|dependency:analyze)\\b.*"),
                            "invalid early reactor lifecycle in " + instruction + ": " + command);
                }
            }
        }
    }

    @Test
    void publicWindowsLaunchersBypassOnlyProcessPolicyAndPreserveExitCodes() throws IOException {
        Path root = locateRoot();
        assertLauncher(root, "certify.cmd", "run-certification.ps1");
        assertLauncher(root, "headless-sim.cmd", "run-headless-sim.ps1");
        String qaLauncher = Files.readString(root.resolve("qa.cmd"))
                .replace("\r\n", "\n");
        assertTrue(qaLauncher.contains("powershell.exe -NoLogo -NoProfile "
                + "-ExecutionPolicy Bypass -File \"%~dp0tools\\qa\\run-all.ps1\" %*"),
                "root QA launcher must forward every argument to run-all.ps1");
        assertTrue(qaLauncher.contains("exit /b %ERRORLEVEL%"),
                "root QA launcher must preserve the failing stage exit code");

        String testing = Files.readString(root.resolve("docs/TESTING.md"));
        assertTrue(testing.contains(".\\qa.cmd test"));
        assertTrue(testing.contains(".\\qa.cmd scenarios fast"));
        assertTrue(testing.contains(".\\tools\\qa\\certify.cmd"));
        assertTrue(testing.contains(".\\tools\\qa\\headless-sim.cmd"));
        assertFalse(testing.contains("gdx-scenarios.cmd"),
                "the retired duplicate scenario launcher must stay undocumented");
    }

    @Test
    void centralQaRunnerKeepsBuildTestsAndScenariosExplicit() throws IOException {
        Path root = locateRoot();
        String runner = Files.readString(root.resolve("tools/qa/run-all.ps1"));

        assertTrue(runner.contains("'build', 'test', 'extended', 'scenarios', 'all', 'list', 'help'"));
        assertTrue(runner.contains("$Action = 'test'"),
                "plain qa.cmd must default to tests, never scenarios");
        assertTrue(runner.contains("'-DskipTests', 'clean', 'package'"),
                "build must be an explicit no-test package operation");
        assertTrue(runner.contains("'clean', 'install'"),
                "test must install the exact checkout before standalone QA");
        assertTrue(runner.contains("'test', '-Pqa-all'"),
                "test must include every replayable non-bot QA lane");
        assertTrue(runner.contains("$certificationParams = @{"),
                "PowerShell scripts require named-parameter hashtable splatting");
        assertTrue(runner.contains("& $certifier @certificationParams"),
                "scenario execution must delegate named options to the one public catalogue");
        assertTrue(runner.contains(".m2\\repository"),
                "the public runner must use the checkout-local dependency cache");
        assertTrue(runner.contains("summary.json"));
        assertTrue(runner.contains("summary.txt"));
    }

    @Test
    void qaRunnersGenerateFreshDefaultsAndPersistReplaySeed() throws IOException {
        Path root = locateRoot();
        String seedHelper = Files.readString(root.resolve("tools/qa/qa-seed.ps1"));
        assertTrue(seedHelper.contains("RandomNumberGenerator]::Create()"),
                "QA default seeds must come from fresh OS entropy");
        assertTrue(seedHelper.contains("ToUInt32"),
                "QA seeds must stay in the safe range used for derived scenario seeds");

        for (String runner : List.of("run-all.ps1", "run-certification.ps1",
                "run-headless-sim.ps1")) {
            String script = Files.readString(root.resolve("tools/qa").resolve(runner));
            assertTrue(script.contains(". (Join-Path $PSScriptRoot 'qa-seed.ps1')"),
                    runner + " must use the shared seed generator");
            assertTrue(script.contains("$PSBoundParameters.ContainsKey('Seed')"),
                    runner + " must preserve an explicit replay seed");
            assertTrue(script.contains("New-CoronaPokerQaSeed"),
                    runner + " must generate a seed when none is supplied");
        }

        String certification = Files.readString(root.resolve("tools/qa/run-certification.ps1"));
        assertTrue(certification.contains("BaseSeed = $Seed"),
                "machine-readable certification summaries must persist the replay seed");
        assertTrue(certification.contains("-StartAtScenario requires the BaseSeed"),
                "continuation must not silently switch to a fresh schedule seed");
        assertTrue(certification.contains("'quick', 'fast', 'balanced', 'stress'"),
                "certifier must expose the full-matrix fast preflight explicitly");
        assertTrue(certification.contains("-StartAtRepeat requires -StartAtScenario"),
                "an exact-repeat checkpoint must not be accepted without a scenario");
        assertTrue(certification.contains("ScenarioRepeats = $ScenarioRepeats"),
                "summaries must persist the schedule needed to resume exactly");
        assertTrue(certification.contains(
                "-Dcoronapoker.qa.gdx.randomConditionHands=$RandomConditionHands"),
                "chance-gated scenarios need a configurable hand budget");
        assertTrue(certification.contains(
                "-Dcoronapoker.qa.gdx.indeterminateRetries=$IndeterminateRetries"),
                "indeterminate chance-gated scenarios need bounded automatic retries");
        assertTrue(certification.contains("'INDETERMINATE'"),
                "chance exhaustion must not be mislabeled as a functional failure");
        assertTrue(certification.contains("\"-Dqa.sim.seed=$scenarioSeed\""),
                "each scenario process must receive its derived replay seed");
        assertTrue(certification.contains("CatalogueOrdinal = $resolved.Count + 1"));
        assertTrue(certification.contains("$test.CatalogueOrdinal"),
                "targeted replay must preserve the failing method's full-catalogue seed");
        assertFalse(certification.contains("'-o'"),
                "the public certifier must work with an empty checkout-local Maven cache");
    }

    @Test
    void certificationModeDefaultsStayDocumented() throws IOException {
        Path root = locateRoot();
        String certification = Files.readString(root.resolve(
                "tools/qa/run-certification.ps1"));
        String testing = Files.readString(root.resolve("docs/TESTING.md"));
        Pattern modePattern = Pattern.compile("(?m)^\\s*"
                + "(quick|fast|balanced|stress) = @\\{ Repeats = (\\d+); "
                + "Soak = (\\d+); HeadsUp = (\\d+); FullMixed = (\\d+); "
                + "FullHuman = (\\d+); WanSoak = (\\d+); WanExtreme = (\\d+) \\}");
        Matcher matcher = modePattern.matcher(certification);
        Map<String, List<String>> defaults = new java.util.LinkedHashMap<>();
        Map<String, List<String>> wanDefaults = new java.util.LinkedHashMap<>();
        while (matcher.find()) {
            defaults.put(matcher.group(1), List.of(matcher.group(2),
                    matcher.group(3), matcher.group(4), matcher.group(5),
                    matcher.group(6)));
            wanDefaults.put(matcher.group(1), List.of(matcher.group(7), matcher.group(8)));
        }

        assertEquals(Set.of("quick", "fast", "balanced", "stress"),
                defaults.keySet(), "certification mode catalogue changed");
        assertEquals("1", defaults.get("balanced").get(0),
                "balanced must run one complete pass by default");
        defaults.forEach((mode, values) -> {
            String catalogue = mode.equals("quick")
                    ? "Critical subset" : "Complete";
            String documentedRow = "| `" + mode + "` | " + catalogue
                    + " | " + String.join(" | ", values) + " |";
            assertTrue(testing.contains(documentedRow),
                    "public mode table differs from runner defaults: " + mode);
        });
        wanDefaults.forEach((mode, values) -> {
            String documentedRow = "| `" + mode + "` | " + String.join(" | ", values) + " |";
            assertTrue(testing.contains(documentedRow),
                    "WAN depth table differs from runner defaults: " + mode);
        });
    }

    @Test
    void testingGuideListsTheGpuCertificationClasses() throws IOException {
        Path root = locateRoot();
        Path tests = root.resolve("modules/coronapoker-gdx/src/test/java");
        Set<String> classes;
        try (var sources = Files.walk(tests)) {
            classes = sources.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith("Test.java") && name.contains("Gpu"))
                    .map(name -> name.substring(0, name.length() - ".java".length()))
                    .collect(Collectors.toSet());
        }
        String guide = Files.readString(root.resolve("docs/TESTING.md"));
        var rows = Pattern.compile("(?m)^\\| `(\\w*Gpu\\w*Test)` \\|").matcher(guide);
        var documented = rows.results().map(match -> match.group(1)).collect(Collectors.toSet());
        assertFalse(classes.isEmpty());
        assertEquals(classes, documented, "Update the GPU table in docs/TESTING.md");
    }

    @Test
    void publicTestingManualScenarioGuideAndDiagramStayDiscoverable()
            throws IOException {
        Path root = locateRoot();
        String readme = Files.readString(root.resolve("README.md"));
        String testing = Files.readString(root.resolve("docs/TESTING.md"));
        String scenarioGuide = Files.readString(root.resolve(
                "docs/ADDING_TEST_SCENARIOS.md"));
        assertTrue(readme.contains("docs/TESTING.md"),
                "README must link the canonical testing manual");
        assertTrue(readme.contains("docs/ADDING_TEST_SCENARIOS.md"),
                "README must link the scenario contributor guide");
        assertTrue(testing.contains("diagrams/testing-certification-flow.png"),
                "testing manual must render its certification diagram");
        assertTrue(testing.contains("ADDING_TEST_SCENARIOS.md"),
                "testing manual must route contributors to the scenario guide");
        assertTrue(scenarioGuide.contains("GdxScenarioContract.CERTIFICATION_SCENARIOS"),
                "scenario guide must identify the one executable catalogue");
        assertTrue(scenarioGuide.contains("CP_E2E_*"),
                "scenario guide must require semantic process markers");
        assertTrue(Files.isRegularFile(root.resolve(
                "docs/diagrams/testing-certification-flow.drawio")),
                "editable Draw.io source is required");
        String diagram = Files.readString(root.resolve(
                "docs/diagrams/testing-certification-flow.drawio"));
        assertTrue(diagram.contains("One executable catalogue"),
                "testing diagram must describe one executable scenario catalogue");
        assertTrue(diagram.contains("Language-neutral label oracles"),
                "testing diagram must include language-neutral functional labels");
        assertFalse(diagram.contains("GDX-only scenarios"),
                "testing diagram must not present new scenarios as a separate lane");
        assertTrue(Files.size(root.resolve(
                "docs/diagrams/testing-certification-flow.png")) > 100_000,
                "exported 2x testing diagram is missing or unexpectedly small");
    }

    @Test
    void everyDrawioSourceHasAnExactResolutionPngExport() throws IOException {
        Path diagrams = locateRoot().resolve("docs/diagrams");
        Map<String, int[]> expectedDimensions = Map.of(
                "bot-architecture", new int[]{2873, 1789},
                "bot-decision-flow", new int[]{2852, 3070},
                "coronapoker-frontend-uml", new int[]{2314, 1335},
                "coronapoker-module-map", new int[]{1714, 1268},
                "crypto-architecture", new int[]{3014, 2602},
                "crypto-hand-sequence", new int[]{3341, 19444},
                "dos-resistance", new int[]{3051, 1665},
                "testing-certification-flow", new int[]{2976, 1954});
        Set<String> sources;
        Set<String> exports;
        try (var paths = Files.list(diagrams)) {
            sources = paths.filter(path -> path.getFileName().toString()
                    .endsWith(".drawio"))
                    .map(path -> baseName(path, ".drawio"))
                    .collect(Collectors.toUnmodifiableSet());
        }
        try (var paths = Files.list(diagrams)) {
            exports = paths.filter(path -> path.getFileName().toString()
                    .endsWith(".png"))
                    .map(path -> baseName(path, ".png"))
                    .collect(Collectors.toUnmodifiableSet());
        }

        assertEquals(expectedDimensions.keySet(), sources,
                "Draw.io source catalogue changed without updating the export contract");
        assertEquals(sources, exports,
                "every Draw.io source must have one PNG export with the same base name");
        for (var expected : expectedDimensions.entrySet()) {
            Path png = diagrams.resolve(expected.getKey() + ".png");
            BufferedImage image = ImageIO.read(png.toFile());
            assertTrue(image != null, "PNG export is unreadable: " + png);
            assertEquals(expected.getValue()[0], image.getWidth(),
                    "PNG width changed: " + png);
            assertEquals(expected.getValue()[1], image.getHeight(),
                    "PNG height changed: " + png);
        }
    }

    @Test
    void publicDocumentationStaysVersionAgnosticAndUsesPlainProse()
            throws IOException {
        Path root = locateRoot();
        String productVersion = projectVersion(root.resolve("pom.xml"),
                "coronapoker");
        List<Path> documents = new ArrayList<>(List.of(
                root.resolve("README.md"),
                root.resolve("CONTRIBUTORS.md"),
                root.resolve("modules/README.md")));
        try (var paths = Files.walk(root.resolve("docs"))) {
            documents.addAll(paths.filter(path -> Files.isRegularFile(path)
                    && path.getFileName().toString().endsWith(".md")).toList());
        }
        try (var paths = Files.walk(root.resolve("tools/qa/src/test/java"))) {
            documents.addAll(paths.filter(path -> Files.isRegularFile(path)
                    && path.getFileName().toString().equals("README.md")).toList());
        }

        for (Path document : documents) {
            String text = Files.readString(document);
            assertFalse(text.contains(productVersion),
                    "documentation must not require edits on every release: "
                    + document);
            assertPlainProseOutsideCode(document, text);
        }
    }

    private static void assertPlainProseOutsideCode(Path document,
            String text) {
        boolean fencedCode = false;
        int lineNumber = 0;
        for (String line : text.split("\\R", -1)) {
            lineNumber++;
            if (line.stripLeading().startsWith("```")) {
                fencedCode = !fencedCode;
            } else if (!fencedCode) {
                assertFalse(line.contains(";"),
                        "semicolon in prose at " + document + ":" + lineNumber);
                assertFalse(line.contains("—") || line.contains("–"),
                        "typographic dash in prose at " + document + ":"
                        + lineNumber);
            }
        }
        assertFalse(fencedCode, "unclosed code fence in " + document);
    }

    private static String baseName(Path path, String extension) {
        String name = path.getFileName().toString();
        return name.substring(0, name.length() - extension.length());
    }

    private static void assertLauncher(Path root, String launcher, String script) throws IOException {
        Path launcherPath = root.resolve("tools/qa").resolve(launcher);
        String command = Files.readString(launcherPath).replace("\r\n", "\n");
        assertTrue(command.contains("powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File \"%~dp0"
                + script + "\" %*"), "launcher must invoke its colocated script with every argument: " + launcher);
        assertTrue(command.contains("exit /b %ERRORLEVEL%"),
                "launcher must propagate the certification result: " + launcher);
    }

    private static String projectVersion(Path pom, String artifactId) throws IOException {
        Pattern versionPattern = Pattern.compile(
                "<artifactId>" + Pattern.quote(artifactId)
                + "</artifactId>\\s*<version>([^<]+)</version>");
        Matcher matcher = versionPattern.matcher(Files.readString(pom));
        assertTrue(matcher.find(), "project version not found in " + pom);
        return matcher.group(1).trim();
    }

    private static Path locateRoot() {
        Path start = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path path = start; path != null; path = path.getParent()) {
            if (Files.isRegularFile(path.resolve("tools/qa/pom.xml"))) {
                return path;
            }
        }
        throw new IllegalStateException("CoronaPoker root not found from " + start);
    }
}
