/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GdxBundledDeckFacesTest {
    @Test
    void everySharedFaceMatchesThePackagedBytesAndEachDeckKeepsAllItsCards(@TempDir Path loose)
            throws Exception {
        var sources = new GdxBundledDeckFaces(deck -> false, loose);
        var digests = new HashMap<String, byte[]>();
        var owners = new HashSet<String>();
        for (String deck : GdxGamePresentationSettings.OFFICIAL_DECKS) {
            var deckOwners = new HashSet<String>();
            int shared = 0;
            for (int i = 0; i < GdxShuffleGeometry.CARDS; i++) {
                String filename = GdxShuffleArtwork.code(i) + ".jpg";
                String source = sources.sourceDeck(deck, filename);
                String original = deck + "/hq/" + filename;
                String owner = source + "/hq/" + filename;
                if (!source.equals(deck)) {
                    shared++;
                    byte[] expected = digests.get(owner);
                    if (expected == null) {
                        expected = digest(owner);
                        digests.put(owner, expected);
                    }
                    assertArrayEquals(expected, digest(original), original + " → " + owner);
                }
                deckOwners.add(owner);
            }
            assertEquals(52, deckOwners.size(), deck);
            assertEquals(List.of("goliat", "coronapoker").contains(deck) ? 0 : 26, shared, deck);
            owners.addAll(deckOwners);
        }
        assertEquals(208, owners.size());
        assertEquals("goliat4", sources.sourceDeck("goliat4", "joker_C.jpg"));
        assertEquals("goliat4", sources.sourceDeck("goliat4", "trasera.jpg"));
        assertEquals("goliat4", sources.sourceDeck("goliat4", "A_C.png"));
        assertEquals("custom", sources.sourceDeck("custom", "A_C.jpg"));
    }

    @Test
    void aModOnEitherEndpointKeepsItsOwnTextureSource(@TempDir Path loose) {
        for (String overridden : List.of("goliat", "goliat4")) {
            var sources = new GdxBundledDeckFaces(overridden::equals, loose);
            assertEquals("goliat4", sources.sourceDeck("goliat4", "A_C.jpg"));
            assertEquals("coronapoker", sources.sourceDeck("coronapoker4", "A_C.jpg"));
        }
    }

    @Test
    void looseArtworkOnEitherEndpointKeepsItsOwnTextureSource(@TempDir Path dir) throws Exception {
        for (String overridden : List.of("goliat", "goliat4")) {
            Path loose = dir.resolve(overridden);
            Path faces = Files.createDirectories(loose.resolve(overridden).resolve("hq"));
            Files.write(faces.resolve("A_C.jpg"), new byte[]{1});
            var sources = new GdxBundledDeckFaces(deck -> false, loose);
            assertEquals("goliat4", sources.sourceDeck("goliat4", "A_C.jpg"));
            assertEquals("coronapoker", sources.sourceDeck("coronapoker4", "A_C.jpg"));
        }
    }

    private static byte[] digest(String name) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var input = GdxBundledDeckFacesTest.class.getResourceAsStream("/images/decks/" + name);
                var sink = new DigestOutputStream(OutputStream.nullOutputStream(), digest)) {
            assertNotNull(input, name);
            input.transferTo(sink);
        }
        return digest.digest();
    }
}
