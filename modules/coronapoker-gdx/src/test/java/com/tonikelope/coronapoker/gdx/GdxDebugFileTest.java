package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tonikelope.coronapoker.DebugLog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class GdxDebugFileTest {

    @Test
    void usesTheSamePerUserDebugDirectoryAsCoronaPoker() {
        assertEquals(Path.of("C:/Users/tester/.coronapoker/Debug")
                .toAbsolutePath().normalize(),
                GdxDebugFile.debugDirectory("C:/Users/tester"));
    }

    @Test
    void debugFileAndPanelShareOrderedJulAndConsoleRecords(@TempDir Path temporary) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Path processLog = temporary.resolve("console.txt");
        Process process = new ProcessBuilder(java, "-Duser.home=" + temporary,
                "-cp", classpath, LogProbe.class.getName(), temporary.toString())
                .redirectErrorStream(true).redirectOutput(processLog.toFile()).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Logging probe timed out");
            assertEquals(0, process.exitValue(), () -> Files.exists(processLog)
                    ? processLog.toString() : "No console output");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        String panel = Files.readString(temporary.resolve("panel.txt"));
        String file = Files.readString(temporary.resolve("file.txt"));
        assertEquals(panel, file);
        assertTrue(panel.contains("stdout\nINFO: arranque de vídeo\n"));
        assertTrue(panel.contains("stderr\nWARNING: aviso de consola\n"));
        assertTrue(panel.contains("SEVERE: fallo de prueba\njava.lang.IllegalStateException: diagnóstico\n"));
        assertEquals(1, panel.lines().filter(line -> line.contains("fallo de prueba")).count());
        Path debugDirectory = GdxDebugFile.debugDirectory(temporary.toString());
        try (var files = Files.list(debugDirectory)) {
            String completed = Files.readString(files.findFirst().orElseThrow());
            assertTrue(completed.startsWith(panel));
            assertTrue(completed.endsWith("stderr\nWARNING: cierre sin salto de línea\n"));
        }
    }

    @Test
    void browsesOlderLogsWithoutLosingTheLiveStream(@TempDir Path directory) throws Exception {
        var current = Files.writeString(directory.resolve("coronapoker_debug_gdx_20261201_190000_100.log"),
                "current file on disk");
        var newer = Files.writeString(directory.resolve("coronapoker_debug_gdx_20261201_181000_300.log"),
                "Último registro\r\nGPU áé ♠\r\n");
        var older = Files.writeString(directory.resolve("coronapoker_debug_gdx_20261130_231248_099.log"),
                "previous day\n");
        Files.writeString(directory.resolve("other.log"), "unrelated");
        Files.createDirectory(directory.resolve("coronapoker_debug_gdx_20261201_200000_999.log"));
        var archives = GdxDebugFile.archives(directory, current);
        assertEquals(List.of(newer, older), archives.stream().map(GdxDebugFile.Archive::file).toList());

        var pending = new ArrayDeque<Runnable>();
        var history = new GdxDebugHistory(() -> archives, pending::add);
        var spanish = new GdxGameText("es");
        assertEquals(0, history.selection());
        assertEquals(List.of("REGISTRO ACTUAL"), history.labels(spanish));
        assertEquals(GdxDebugHistory.Update.NONE, history.update());
        pending.remove().run();
        assertEquals(GdxDebugHistory.Update.NONE, history.update());
        assertEquals(List.of("REGISTRO ACTUAL", "2026-12-01 18:10:00.300", "2026-11-30 23:12:48.099"),
                history.labels(spanish));
        history.select(1);
        pending.remove().run();
        assertEquals(GdxDebugHistory.Update.ARCHIVE_LOADED, history.update());
        DebugLog.appendConsoleLine("history test", Level.INFO, "live marker while browsing");
        assertEquals(List.of("Último registro", "GPU áé ♠"), history.displayedLines());
        assertEquals(Files.readString(newer), history.displayedText());
        assertEquals(history.displayedText(), history.shareContent().snapshot());
        assertEquals(GdxDebugShareServer.LogKind.DEBUG, history.shareContent().kind());

        history.select(2);
        pending.remove().run();
        history.select(GdxDebugHistory.CURRENT);
        assertEquals(GdxDebugHistory.Update.NONE, history.update());
        assertEquals(GdxDebugHistory.CURRENT, history.selection());
        assertEquals(3, history.labels(spanish).size());
        assertTrue(history.displayedText().contains("live marker while browsing"));
        assertTrue(history.shareContent().snapshot().contains("live marker while browsing"));
    }

    @Test
    void archiveReadFailureLeavesTheDisplayedLogAvailable(@TempDir Path directory) throws Exception {
        var file = Files.writeString(directory.resolve("coronapoker_debug_gdx_20261130_231248_099.log"),
                "saved log");
        var archives = GdxDebugFile.archives(directory, null);
        var history = new GdxDebugHistory(() -> archives, Runnable::run);
        history.update();
        history.select(1);
        history.update();
        Files.delete(file);
        history.select(1);
        assertEquals(GdxDebugHistory.Update.READ_FAILED, history.update());
        assertEquals("saved log", history.displayedText());
        assertEquals(1, history.selection());
    }

    public static final class LogProbe {
        public static void main(String[] args) throws Exception {
            Locale.setDefault(Locale.forLanguageTag("es-ES"));
            Path file = GdxDebugFile.install();
            DebugLog.install();
            System.out.print("arranque ");
            System.out.println("de vídeo");
            System.err.println("aviso de consola");
            Logger.getLogger(LogProbe.class.getName()).log(Level.SEVERE,
                    "fallo de prueba", new IllegalStateException("diagnóstico"));
            Path temporary = Path.of(args[0]);
            Files.writeString(temporary.resolve("file.txt"), Files.readString(file));
            Files.writeString(temporary.resolve("panel.txt"), DebugLog.snapshot());
            System.err.print("cierre sin salto de línea");
        }
    }
}
