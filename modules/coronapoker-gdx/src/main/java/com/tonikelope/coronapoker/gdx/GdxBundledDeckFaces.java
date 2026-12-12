/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/** Selects a single packaged source for identical official card faces. */
final class GdxBundledDeckFaces {
    private record SharedSuits(String source, String suits) {}

    // Checked against the packaged JPEGs by GdxBundledDeckFacesTest.
    private static final Map<String, SharedSuits> SHARED = Map.of(
            "goliat4", new SharedSuits("goliat", "CP"),
            "coronapoker4", new SharedSuits("coronapoker", "CP"),
            "interstate60-goliat", new SharedSuits("goliat", "DT"),
            "interstate60", new SharedSuits("coronapoker", "DT"));

    private final Map<String, SharedSuits> aliases;

    GdxBundledDeckFaces(Predicate<String> modDeck, Path looseDecks) {
        // Desktop internal handles can read a loose file before the packaged one.
        Map<String, Boolean> overridden = new HashMap<>();
        Predicate<String> hasOverride = deck -> overridden.computeIfAbsent(deck,
                name -> modDeck.test(name) || Files.exists(looseDecks.resolve(name).resolve("hq")));
        Map<String, SharedSuits> enabled = new HashMap<>();
        SHARED.forEach((deck, shared) -> {
            if (!hasOverride.test(deck) && !hasOverride.test(shared.source())) {
                enabled.put(deck, shared);
            }
        });
        aliases = Map.copyOf(enabled);
    }

    String sourceDeck(String deck, String filename) {
        SharedSuits shared = aliases.get(deck);
        if (shared == null || !filename.endsWith(".jpg")) return deck;
        int suit = filename.length() - 5;
        boolean face = (suit == 2 && filename.charAt(1) == '_'
                && "23456789AJQK".indexOf(filename.charAt(0)) >= 0)
                || (suit == 3 && filename.startsWith("10_"));
        return face && shared.suits().indexOf(filename.charAt(suit)) >= 0 ? shared.source() : deck;
    }
}
