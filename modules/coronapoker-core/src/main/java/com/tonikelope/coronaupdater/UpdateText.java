package com.tonikelope.coronaupdater;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/** Uses the same language selection as the game, including both Portuguese variants. */
public final class UpdateText {
    static final List<String> LANGUAGES = List.of(
            "es", "en", "af-ZA", "bg-BG", "ca-ES", "cs-CZ", "da-DK", "de-DE", "fr-FR", "gd-GB",
            "gl-ES", "el-GR", "it-IT", "ja-JP", "lt-LT", "hu-HU", "nl-NL", "nb-NO", "pl-PL",
            "pt-BR", "pt-PT", "ru-RU", "zh-CN", "sk-SK", "fi-FI", "sv-SE", "ta-IN", "tr-TR", "uk-UA", "vi-VN");

    private final Properties messages = new Properties();
    private final String language;

    public UpdateText(String requested) {
        language = resolve(requested);
        try (var stream = UpdateText.class.getResourceAsStream("/updater/" + language + ".properties")) {
            if (stream == null) throw new IOException("Missing updater language " + language);
            messages.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Old clients pass only an optional Spanish flag. Read the game's saved choice otherwise. */
    static UpdateText previousClient(boolean spanish, Path file) {
        if (spanish) return new UpdateText("es");
        Properties settings = new Properties();
        if (Files.isRegularFile(file)) {
            try (var in = Files.newInputStream(file)) {
                settings.load(in);
            } catch (IOException | IllegalArgumentException ignored) {
                settings.clear();
            }
        }
        return new UpdateText(settings.getProperty("lenguaje"));
    }

    static String resolve(String tag) {
        Locale locale = tag == null || tag.isBlank() ? Locale.getDefault()
                : Locale.forLanguageTag(tag.strip().replace('_', '-'));
        String exact = locale.stripExtensions().toLanguageTag();
        for (String option : LANGUAGES) if (option.equalsIgnoreCase(exact)) return option;
        String code = locale.getLanguage();
        if ("no".equals(code)) return "nb-NO";
        if ("zh".equals(code) && ("Hant".equals(locale.getScript())
                || List.of("TW", "HK", "MO").contains(locale.getCountry()))) return "en";
        for (String option : LANGUAGES) {
            if (option.equals(code) || option.startsWith(code + "-")) return option;
        }
        return "en";
    }

    public String language() { return language; }
    public String get(String key) { return messages.getProperty(key, key); }

    public String describe(Throwable error, String fallback) {
        String key = fallback;
        String log = "", backup = "";
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof UpdateProblem problem) {
                switch (problem.key) {
                    case "backup" -> backup = "\n" + get("backup") + "\n" + problem.path;
                    case "log" -> {
                        key = "startupFailed";
                        log = "\n" + get("log") + "\n" + problem.path;
                    }
                    default -> key = problem.key;
                }
            }
        }
        return get(key) + log + backup;
    }
}
