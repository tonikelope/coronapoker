package com.tonikelope.coronaupdater;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class UpdateTextTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void allGameLanguagesHaveCompleteResources() {
        assertEquals(30, UpdateText.LANGUAGES.size());
        for (String tag : UpdateText.LANGUAGES) {
            var text = new UpdateText(tag.replace('-', '_'));
            assertEquals(tag, text.language());
            for (String key : "updating updatingMod installMod checking confirmCancel downloadFailed installFailed startupFailed invalid busy log backup restarting yes no retry cancel".split(" ")) {
                assertNotEquals(tag + " / " + key, key, text.get(key));
                assertFalse(text.get(key).isBlank());
            }
        }
        assertEquals("pt-PT", UpdateText.resolve("pt_PT"));
        assertEquals("pt-BR", UpdateText.resolve("pt"));
        assertEquals("en", UpdateText.resolve("zh-Hant"));
        assertEquals("nb-NO", UpdateText.resolve("no"));
        assertEquals("es", UpdateText.resolve("es-MX"));
    }

    @Test public void standaloneRespectsGameLanguageAheadOfDesktopLocale() throws Exception {
        Path file = temporary.newFile().toPath();
        Files.writeString(file, "lenguaje=ja-JP\n");
        assertEquals("ja-JP", UpdateText.previousClient(false, file).language());
        assertEquals("es", UpdateText.previousClient(true, file).language());
        Files.writeString(file, "lenguaje=ca_ES\n");
        assertEquals("ca-ES", UpdateText.previousClient(false, file).language());
        Files.writeString(file, "lenguaje=en\n");
        assertEquals("en", UpdateText.previousClient(false, file).language());
    }

    @Test public void translatedErrorsRetainRecoveryPathsWithoutLeakingRawExceptions() {
        var text = new UpdateText("es");
        var failure = new UpdateProblem("backup", "internal message", Path.of("old.jar"),
                new UpdateProblem("log", "unexpected error", Path.of("startup.log"), null));
        String visible = text.describe(failure, "installFailed");
        assertTrue(visible.contains("arrancar"));
        assertTrue(visible.contains("Registro\nstartup.log"));
        assertTrue(visible.contains("Copia anterior\nold.jar"));
        assertFalse(visible.contains("unexpected error"));
        assertFalse(visible.contains("internal message"));
    }
}
