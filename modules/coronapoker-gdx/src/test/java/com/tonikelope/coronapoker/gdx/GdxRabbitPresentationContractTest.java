package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

final class GdxRabbitPresentationContractTest {

    @Test
    void neighbouringStickersBreakAwayInOrderAndFinishWithinTheOriginalClock() {
        for (int count = 1; count <= 5; count++) {
            for (int order = 0; order < count; order++) {
                assertEquals(0f, GdxRabbitPeel.progress(0f, order, count));
                assertEquals(1f, GdxRabbitPeel.progress(1f, order, count));
                float halfway = GdxRabbitPeel.progress(.5f, order, count);
                if (order > 0) {
                    assertTrue(halfway < GdxRabbitPeel.progress(.5f, order - 1, count));
                }
                assertEquals(.5f, halfway, .09f);
            }
        }
    }

    @Test
    void adhesionLineStaysPutWhileTheTipSettlesAndClearsTheWideTenIndex() {
        float previous = GdxRabbitPeel.front(0f);
        assertEquals(0f, previous);
        for (int frame = 1; frame <= 240; frame++) {
            float current = GdxRabbitPeel.front(frame / 240f);
            assertTrue(current >= previous, "The exposed corner must not reattach");
            previous = current;
        }
        // In the normalized card the diagonal through the centre is u + v = 1.
        // Leave extra clearance for the leftmost spade in perspective.
        assertTrue(previous >= 1.05f && previous < 1.10f);
        assertEquals(previous, GdxRabbitPeel.front(.95f));
    }

    @Test
    void coveredRabbitCardsIgnoreTheEndedHandDisabledFade() {
        assertEquals(1f, CoronaPokerGdxTable.rabbitRestingAlpha(true, 0.30f));
        assertEquals(0.30f,
                CoronaPokerGdxTable.rabbitRestingAlpha(false, 0.30f));
    }

    @Test
    void rabbitCostChipMatchesTheOriginalSwingTableLifetimeRule() {
        assertEquals(CoronaPokerGdxTable.RabbitCostChipKind.NONE,
                CoronaPokerGdxTable.rabbitCostChipKind(1, 8));
        assertEquals(CoronaPokerGdxTable.RabbitCostChipKind.NONE,
                CoronaPokerGdxTable.rabbitCostChipKind(2, 0));
        assertEquals(CoronaPokerGdxTable.RabbitCostChipKind.SMALL_BLIND,
                CoronaPokerGdxTable.rabbitCostChipKind(2, 1));
        assertEquals(CoronaPokerGdxTable.RabbitCostChipKind.SMALL_BLIND,
                CoronaPokerGdxTable.rabbitCostChipKind(3, 1));
        assertEquals(CoronaPokerGdxTable.RabbitCostChipKind.BIG_BLIND,
                CoronaPokerGdxTable.rabbitCostChipKind(3, 2));
    }

    @Test
    void packagesTheRabbitCoverArtwork() throws Exception {
        BufferedImage covered = image("/images/bugs2.png");
        assertEquals(484, covered.getWidth());
        assertEquals(652, covered.getHeight());
    }

    @Test
    void rabbitPeelUsesTheRoundedCoverAndShadesBothSidesOfTheMesh() {
        String shader = CoronaPokerGdxTable.RABBIT_PEEL_FRAGMENT_SHADER;

        assertTrue(shader.contains("uniform sampler2D u_texture;"));
        assertTrue(shader.contains(
                "sampleCardArtwork(u_texture, v_texCoords)"));
        assertTrue(shader.contains("softCardCoverage(v_texCoords,"));
        assertTrue(shader.contains("gl_FrontFacing"));
        assertFalse(shader.contains("u_overlayTexture"));
        assertTrue(shader.contains("uniform vec4 u_highlight;"));
        assertTrue(shader.contains(
                "mix(pixel.rgb, u_highlight.rgb, u_highlight.a)"),
                "Rabbit cards must honor the existing yellow hand highlight");
    }

    @Test
    void rabbitHandHighlightTintsTheCoveredAndPeeledLayers()
            throws Exception {
        String source = Files.readString(Path.of("src", "main", "java",
                "com", "tonikelope", "coronapoker", "gdx",
                "CoronaPokerGdxTable.java"), StandardCharsets.UTF_8);
        int start = source.indexOf("private void drawLiveRabbitCard(");
        int end = source.indexOf("private void drawRabbitCostChip(", start);
        assertTrue(start >= 0 && end > start);
        String method = source.substring(start, end);

        assertTrue(method.contains(
                "drawRabbitCoveredCard(placement, alpha, showdownTint);"),
                "the yellow highlight must cover the still-covered card area");
        assertTrue(method.contains(
                "drawRabbitPeelLayer(liveCardFace(card.code()), placement, 1f,"),
                "the revealed Rabbit layer must remain highlighted too");
    }

    @Test
    void regularCardShaderKeepsArtworkScaleWhileExpandingOnlyItsAaCanvas() {
        String shader = CoronaPokerGdxTable.CARD_FRAGMENT_SHADER;

        assertTrue(shader.contains("uniform float u_canvasScale;"));
        assertTrue(shader.contains("* u_canvasScale + vec2(0.5)"));
        assertTrue(shader.contains("roundedCardCoverage(sourceUv)"));
        assertTrue(shader.contains("if (mask <= 0.001) discard;"),
                "transparent guard pixels should not perform texture reads");
        assertTrue(shader.contains(
                "sampleCardArtwork(u_texture, sourceUv)"));
        assertTrue(shader.contains(
                "sampleCardArtwork(u_frontTexture, sourceUv)"));
        assertTrue(shader.contains(
                "texture2D(artwork, uv, u_artworkLodBias)"),
                "all cards must receive the selected mode's LOD policy");
        assertFalse(shader.contains("cardArtworkContrast"),
                "the lab-selected profiles must not restore colour heuristics");
    }

    private static BufferedImage image(String resource) throws Exception {
        try (var stream = GdxRabbitPresentationContractTest.class
                .getResourceAsStream(resource)) {
            assertNotNull(stream, resource);
            BufferedImage image = ImageIO.read(stream);
            assertNotNull(image, resource);
            return image;
        }
    }
}
