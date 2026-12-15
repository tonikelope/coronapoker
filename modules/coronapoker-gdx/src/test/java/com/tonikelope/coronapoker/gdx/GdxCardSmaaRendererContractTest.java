/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

final class GdxCardSmaaRendererContractTest {

    @Test
    void keepsEveryTargetAtNativeResolutionWithSafeDimensionChecks() {
        assertTrue(GdxCardSmaaRenderer.fitsMaximumTextureSize(
                3_840, 2_160, 8_192));
        assertFalse(GdxCardSmaaRenderer.fitsMaximumTextureSize(
                8_193, 2_160, 8_192));
        assertFalse(GdxCardSmaaRenderer.fitsMaximumTextureSize(
                3_840, 0, 8_192));
    }

    @Test
    void tableRoutesPrivateAndCommunityCardsThroughTheSameSmaaLayer()
            throws IOException {
        String table = Files.readString(source("CoronaPokerGdxTable.java"));
        String holeCards = method(table,
                "private void drawHoleCards(boolean foregroundRevealFlights)",
                "private boolean beginCardSmaaLayer()");
        String community = method(table,
                "private void drawCardsAndPot(float cx, float cy, float tableWidth)",
                "private void drawPotPanelSurface()");

        assertTrue(holeCards.contains("beginCardSmaaLayer()"));
        assertTrue(holeCards.contains(
                "drawLiveHoleCards(foregroundRevealFlights)"));
        assertTrue(holeCards.contains("finishCardSmaaLayer()"));
        assertTrue(community.contains("beginCardSmaaLayer()"));
        assertTrue(community.contains("drawLiveCommunityCards("));
        assertTrue(community.contains("finishCardSmaaLayer()"));
    }

    @Test
    void emptyCardLayersAreRejectedBeforeAllocatingGpuPasses()
            throws IOException {
        assertFalse(CoronaPokerGdxTable.cardLayerHasContent(
                false, false, false, false));
        assertTrue(CoronaPokerGdxTable.cardLayerHasContent(
                false, true, false, false));
        assertTrue(CoronaPokerGdxTable.cardLayerHasContent(
                false, false, true, false));
        assertTrue(CoronaPokerGdxTable.cardLayerHasContent(
                false, false, false, true));
        assertFalse(CoronaPokerGdxTable.cardLayerHasContent(
                true, true, true, true));

        String table = Files.readString(source("CoronaPokerGdxTable.java"));
        String holeCards = method(table,
                "private void drawHoleCards(boolean foregroundRevealFlights)",
                "private boolean beginCardSmaaLayer()");
        String community = method(table,
                "private void drawCardsAndPot(float cx, float cy, float tableWidth)",
                "private void drawPotPanelSurface()");
        assertTrue(holeCards.indexOf("hasForegroundHoleCardLayerContent()")
                < holeCards.indexOf("beginCardSmaaLayer()"));
        assertTrue(holeCards.indexOf("hasBackgroundHoleCardLayerContent()")
                < holeCards.indexOf("beginCardSmaaLayer()"));
        assertTrue(community.indexOf("hasCommunityCardLayerContent()")
                < community.indexOf("beginCardSmaaLayer()"));
    }

    @Test
    void identicalRoundedCardStateCanRemainInOnePhysicalBatch() {
        assertTrue(CoronaPokerGdxTable.sameCardShaderConfiguration(
                null, null, 0f, false, 1.4f, 0f, 0f,
                null, null, 0f, false, 1.4f, 0f, 0f));
        assertFalse(CoronaPokerGdxTable.sameCardShaderConfiguration(
                null, null, 0f, false, 1.4f, 0f, 0f,
                null, null, 0f, true, 1.4f, 0f, 0f));
        assertFalse(CoronaPokerGdxTable.sameCardShaderConfiguration(
                null, null, 0f, false, 1.4f, 0f, 0f,
                null, null, 0.01f, false, 1.4f, 0f, 0f));
        assertFalse(CoronaPokerGdxTable.sameCardShaderConfiguration(
                null, null, 0f, false, 1.4f, 0f, 0f,
                null, null, 0f, false, 1.41f, 0f, 0f));
        assertFalse(CoronaPokerGdxTable.sameCardShaderConfiguration(
                null, null, 0f, false, 1.4f, 0f, 0f,
                null, null, 0f, false, 1.4f, 1f, 0f));
        assertFalse(CoronaPokerGdxTable.sameCardShaderConfiguration(
                null, null, 0f, false, 1.4f, 0f, 0f,
                null, null, 0f, false, 1.4f, 0f, 0.31f));
    }

    @Test
    void emptyPassPredicatesRetainEveryTransientCardOwner()
            throws IOException {
        String table = Files.readString(source("CoronaPokerGdxTable.java"));
        String foreground = method(table,
                "private boolean hasForegroundHoleCardLayerContent()",
                "private boolean hasBackgroundHoleCardLayerContent()");
        String background = method(table,
                "private boolean hasBackgroundHoleCardLayerContent()",
                "static boolean cardLayerHasContent(");
        String community = method(table,
                "private boolean hasCommunityCardLayerContent()",
                "private void drawPotPanelSurface()");

        assertTrue(foreground.contains("TableVisualEvent.DealHoleCard"));
        assertTrue(foreground.contains("liveHoleReveal != null"));
        assertTrue(background.contains("liveHoleSwap != null"));
        assertTrue(background.contains("liveHoleFold != null"));
        assertTrue(background.contains("liveHoleReveal != null"));
        assertTrue(background.contains("isRestingHoleCardVisible("));
        assertTrue(community.contains("TableVisualEvent.DealCommunityCard"));
        assertTrue(community.contains("liveCommunityReveal != null"));
        assertTrue(community.contains("liveRabbitReveal != null"));
        assertTrue(community.contains("liveShuffle != null"));
    }

    @Test
    void tableKeepsEveryLiveCardFamilyInsideAnSmaaOwnedPass()
            throws IOException {
        String table = Files.readString(source("CoronaPokerGdxTable.java"));
        String scene = method(table, "private void drawTableScene()",
                "private void drawTableBranding(float height)");
        String holeCards = method(table,
                "private void drawLiveHoleCards(boolean foregroundFlights)",
                "static boolean shouldCompositeDisabledHoleCards(");
        String communityCards = method(table,
                "private void drawLiveCommunityCards(float cx, float cardY, float cardW,",
                "private boolean hasActiveCommunityFlight(int slot)");

        int rearHoleCards = scene.indexOf("drawHoleCards(false)");
        int seats = scene.indexOf("drawSeats()", rearHoleCards);
        int community = scene.indexOf("drawCardsAndPot(", seats);
        int foregroundHoleCards = scene.indexOf("drawHoleCards(true)",
                community);
        assertTrue(rearHoleCards >= 0 && seats > rearHoleCards
                        && community > seats
                        && foregroundHoleCards > community,
                "card layers must retain their intentional depth order");

        assertTrue(holeCards.contains("drawDisabledHoleCardsLayer("));
        assertTrue(holeCards.contains("drawLiveHoleFoldLayer("));
        assertTrue(holeCards.contains("drawLiveHoleSwap("));
        int reveal = holeCards.indexOf("drawLiveHoleReveal(seat, cardBack)");
        int flight = holeCards.indexOf("drawDealtCardFlight(");
        assertTrue(reveal > holeCards.indexOf("if (!foregroundFlights)") && reveal < flight,
                "The seat must keep ownership of a turning pair until it settles");
        assertTrue(holeCards.contains("drawLiveRestingCard("));
        assertTrue(holeCards.contains("TableVisualEvent.DealHoleCard"));
        assertTrue(holeCards.contains("drawFlatPlasticReveal("));

        assertTrue(communityCards.contains("drawLiveRabbitRevealCard("));
        assertTrue(communityCards.contains("drawLiveCommunityRevealCard("));
        assertTrue(communityCards.contains("drawLiveRestingCard("));
        assertTrue(communityCards.contains(
                "TableVisualEvent.DealCommunityCard"));
    }

    @Test
    void nestedFoldAndShowdownLayerUsesTheOuterSmaaTarget()
            throws IOException {
        String table = Files.readString(source("CoronaPokerGdxTable.java"));
        String ensure = method(table,
                "private void ensureDisabledHoleCardsLayer()",
                "private void drawLiveHoleFoldLayer(Texture cardBack)");
        String restore = method(table,
                "private void restoreParentFramebufferAfterNestedPass()",
                "private void drawLiveCommunityCards(float cx, float cardY, float cardW,");

        assertTrue(ensure.contains("cardSmaaRenderer.activeWidth()"));
        assertTrue(ensure.contains("cardSmaaRenderer.activeHeight()"));
        assertTrue(restore.contains("cardSmaaRenderer.resumeAfterNestedPass()"));
    }

    @Test
    void everyCardPassReadsTheCurrentLiveSettingAndPhysicalBackbuffer()
            throws IOException {
        String table = Files.readString(source("CoronaPokerGdxTable.java"));
        String begin = method(table,
                "private boolean beginCardSmaaLayer()",
                "private void finishCardSmaaLayer()");

        assertTrue(begin.contains(
                "presentationSettings.requestedCardRenderingMode()"));
        assertTrue(begin.contains("Gdx.graphics.getBackBufferWidth()"));
        assertTrue(begin.contains("Gdx.graphics.getBackBufferHeight()"));
        assertTrue(begin.contains("cardSmaaEnabled(quality)"));
        assertTrue(begin.contains("RENDERING_NATIVE"));
        assertFalse(begin.contains("settingsOpened"));
    }

    @Test
    void smoothModePrefiltersSharedCardArtworkBeforeRasterization()
            throws IOException {
        String table = Files.readString(source("CoronaPokerGdxTable.java"));
        String artwork = CoronaPokerGdxTable.CARD_ARTWORK_SAMPLING_GLSL;
        String regular = method(table,
                "private void configureCardShader(Texture front, Texture cardBack,",
                "private void setCardShowdownOverlay(boolean highlighted)");
        String rabbit = method(table,
                "private void useRabbitPeelShader(LiveCardPlacement placement, float progress,",
                "private void configureCardShader(Texture front, float angle,");

        assertEquals(16, CoronaPokerGdxTable.cardArtworkSmoothSampleCount());
        assertTrue(artwork.contains("uniform float u_artworkSmooth"));
        assertTrue(artwork.contains("uniform float u_artworkLodBias"));
        assertTrue(artwork.contains("if (u_artworkSmooth < 0.5 && u_extraArtworkSampling < 0.5) {"));
        assertTrue(artwork.contains("return 0.25 * (texture2D(artwork"));
        assertTrue(artwork.contains("vec2 uvDx = dFdx(uv)"));
        assertTrue(artwork.contains("vec2 uvDy = dFdy(uv)"));
        assertEquals(16, occurrences(artwork,
                "resolved += texture2D(artwork"));
        assertEquals(16, occurrences(method(artwork, "vec4 sampleCardBox(", "vec4 cardSamplePair("),
                ", lodBias)"));
        assertEquals(4, occurrences(method(artwork, "vec2 x = uvDx * 0.25;", "if (u_extraArtworkSampling >"),
                ", lodBias)"));
        assertTrue(artwork.contains("return resolved * 0.0625"));
        String oblique = method(artwork, "vec4 sampleTableCard(", "uniform float u_tableArtworkLodOffset");
        assertEquals(8, occurrences(oblique, "cardSamplePair(artwork,"));
        assertEquals(2, occurrences(method(artwork, "vec4 cardSamplePair(", "vec4 sampleTableCard("),
                "texture2D(artwork,"));
        assertTrue(oblique.contains("return color * 0.0625"));
        assertTrue(artwork.contains("return sampleTableCard(image, uv, dx, dy, bias, layerScale, true)"));
        assertTrue(artwork.contains("return sampleTableCard(artwork, uv, uvDx, uvDy, lodBias, 1.0, false)"));
        assertFalse(artwork.toLowerCase().contains("sharpen"));
        assertTrue(regular.contains(
                "setUniformf(\"u_artworkSmooth\""));
        assertTrue(regular.contains(
                "setUniformf(\"u_artworkLodBias\""));
        assertTrue(regular.contains(
                "setUniformf(\"u_extraArtworkSampling\""));
        assertTrue(rabbit.contains(
                "setUniformf(\"u_artworkSmooth\""));
        assertTrue(rabbit.contains(
                "setUniformf(\"u_extraArtworkSampling\""));
        assertTrue(rabbit.contains(
                "setUniformf(\"u_artworkLodBias\""));
        assertEquals(1f, GdxCardSampling.shaderValue(GdxCardSmaaRenderer.RENDERING_SMOOTH));
        assertEquals(1f, GdxCardSampling.shaderValue(GdxCardSmaaRenderer.RENDERING_SMOOTH_AF));
        assertEquals(CoronaPokerGdxTable.cardArtworkLodBias(GdxCardSmaaRenderer.RENDERING_SMOOTH),
                CoronaPokerGdxTable.cardArtworkLodBias(GdxCardSmaaRenderer.RENDERING_SMOOTH_AF));
        assertEquals(-1f, GdxCardSampling.shaderValue(GdxCardSmaaRenderer.RENDERING_BALANCED));
        assertTrue(artwork.contains("if (u_artworkSmooth < -0.5) return texture2D(artwork, uv)"));
        assertEquals(0f, CoronaPokerGdxTable.cardArtworkLodBias(
                GdxCardSmaaRenderer.RENDERING_NATIVE));
        assertEquals(-0.25f, CoronaPokerGdxTable.cardArtworkLodBias(
                GdxCardSmaaRenderer.RENDERING_SMOOTH));
        assertFalse(CoronaPokerGdxTable.cardSmaaEnabled(
                GdxCardSmaaRenderer.RENDERING_NATIVE));
        assertFalse(CoronaPokerGdxTable.cardSmaaEnabled(
                GdxCardSmaaRenderer.RENDERING_SMOOTH));
    }

    @Test
    void usesOfficialThreePassUltraSmaaWithoutSupersampling()
            throws IOException {
        String smaa = Files.readString(source("GdxCardSmaaRenderer.java"));
        String blend = Files.readString(resource("smaa-blend.frag"));

        assertTrue(smaa.contains("SMAA_PRESET_ULTRA"));
        assertTrue(smaa.contains("SMAA_EDGES_COLOR"));
        assertTrue(smaa.contains("edgesShader.begin()"));
        assertTrue(smaa.contains("weightsShader.begin()"));
        assertTrue(smaa.contains("blendShader.begin()"));
        assertTrue(smaa.contains("area.png"));
        assertTrue(smaa.contains("search.png"));
        assertTrue(smaa.contains("TextureFilter.Linear"));
        assertFalse(smaa.contains("supersampledDimension"));
        assertFalse(smaa.contains("u_linearScale"));
        assertEquals(0.72f,
                GdxCardSmaaRenderer.interiorEdgeBlendStrength());
        assertTrue(blend.contains(
                "color = mix(original, color, resolveStrength)"));
        assertTrue(blend.contains(
                "float resolveStrength = mix(uInteriorEdgeBlendStrength, 1.0"));
        assertFalse(blend.contains("thinStroke"));
        assertFalse(blend.contains("sharpen"),
                "selective SMAA must not add an image-sharpening pass");

        assertTrue(Files.isRegularFile(resource("area.png")));
        assertTrue(Files.isRegularFile(resource("search.png")));
        assertTrue(Files.isRegularFile(resource("LICENSE.txt")));
    }

    private static int occurrences(String value, String token) {
        int count = 0;
        int offset = 0;
        while ((offset = value.indexOf(token, offset)) >= 0) {
            count++;
            offset += token.length();
        }
        return count;
    }

    @Test
    void preservesPremultipliedAlphaAndRestoresSharedGlState()
            throws IOException {
        String smaa = Files.readString(source("GdxCardSmaaRenderer.java"));

        assertTrue(smaa.contains("useStraightAlphaCapture(batch)"));
        assertTrue(smaa.contains("usePremultipliedComposite(batch)"));
        assertTrue(smaa.contains("Gdx.gl.glBlendFuncSeparate"));
        assertTrue(smaa.contains("GL20.GL_ONE_MINUS_SRC_ALPHA"));
        assertTrue(smaa.contains("Gdx.gl.glActiveTexture(GL20.GL_TEXTURE0)"));
        int composite = smaa.indexOf("drawPass(blendShader,");
        int effective = smaa.indexOf(
                "effectiveRenderingMode = activeRenderingMode");
        assertTrue(composite >= 0 && effective > composite);
        assertTrue(smaa.contains(
                "effectiveRenderingMode = RENDERING_NATIVE"));
        assertTrue(smaa.contains(
                "lastAttemptedRenderingMode == requestedRenderingMode"));
    }

    private static String method(String source, String startText,
            String endText) {
        int start = source.indexOf(startText);
        int end = source.indexOf(endText, start);
        assertTrue(start >= 0 && end > start);
        return source.substring(start, end);
    }

    private static Path source(String filename) {
        return Path.of("src", "main", "java", "com", "tonikelope",
                "coronapoker", "gdx", filename);
    }

    private static Path resource(String filename) {
        return Path.of("src", "main", "resources", "smaa", filename);
    }
}
