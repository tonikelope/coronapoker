package com.tonikelope.coronapoker.gdx;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class GdxRenderThreadBudgetWiringTest {

    @Test
    void tableHasNoDeadFrameStatisticsOrDuplicateMonitorPolling()
            throws Exception {
        String table = source("CoronaPokerGdxTable.java");
        assertFalse(table.contains("recordFrame("));
        assertFalse(table.contains("frameSamples"));
        assertFalse(table.contains("getDisplayMode(monitor)"));
        assertTrue(table.contains("networkBlockCache.update(delta"));
        assertTrue(table.contains("Set<String> completedRacks = null;"));
        assertTrue(table.contains(
                "if (completedRacks == null) completedRacks = new HashSet<>();"));
        assertFalse(method(table, "static boolean isActionableTurn(",
                "static boolean isActionableTurn(TableSnapshot snapshot, "
                        + "String nickname,\n").contains(".stream()"));
        assertFalse(method(table,
                "boolean isLiveReconnectingPlayer(String nickname)",
                "private Texture tableAvatar(").contains(".stream()"));
    }

    @Test
    void frontendAndTableDrawFromTheLowFrequencyNetworkCache()
            throws Exception {
        String frontend = source("GdxFrontendScreen.java");
        String table = source("CoronaPokerGdxTable.java");
        assertTrue(frontend.contains("networkBlockCache.update(frameDelta"));
        assertTrue(frontend.contains("networkBlockCache.current()"));
        assertTrue(table.contains("networkBlockCache.current()"));
    }

    @Test
    void tablePreparationDoesNotBurstChipTexturesOrCompeteOnCommonPool()
            throws Exception {
        String table = source("CoronaPokerGdxTable.java");
        assertFalse(table.contains("createChipTexturePair("));
        assertTrue(table.contains("createNextChipTexture(chipStep)"));
        assertTrue(table.contains("CHIP_TEXTURES_PER_COLOR = 1"));
        assertTrue(table.contains("worker.setPriority(Thread.MIN_PRIORITY)"));
        assertTrue(table.contains("}, creationPreparationExecutor);"));
        String preparation = method(table, "boolean createNextPhase()", "private static Texture createSolidTexture(");
        assertFalse(preparation.contains("case 9, 10 ->"));
        assertTrue(preparation.contains("case 9 ->"));
        assertTrue(preparation.contains("case 10 ->"));
        assertTrue(table.contains("if (!modalBackdropBlur.prepareNextPass("));
        assertTrue(table.contains("modalBackdropBlur.prepareNextPass("));
        assertTrue(table.contains("createNextTableFinalizationStep()"));
        assertTrue(table.contains("Recheck immediately before handoff"));
        assertTrue(table.contains("private boolean createNextGraphicsCore() {\n"
                + "        switch (creationResourceIndex) {"));
        assertTrue(table.contains(
                "case 1 -> shapes = new GdxTableShapeRenderer(65_536);"));
        assertTrue(table.contains("case 2 -> batch = new SpriteBatch(2000);"));
        assertTrue(table.contains("case 11 -> {\n"
                + "                if (!modalBackdropBlur.prepareNextPass("));
        assertTrue(table.contains(
                "private boolean createNextTableFinalizationStep() {\n"
                + "        switch (creationResourceIndex) {"));

        String blur = source("GdxModalBackdropBlur.java");
        assertTrue(blur.contains("boolean prepareNextBuffer("));
        assertTrue(blur.contains("backdrop = createBuffer(width, height)"));
        assertTrue(blur.contains("scratch = createBuffer(width, height)"));
        assertTrue(blur.contains("void blurPresentedScene("));
        assertTrue(blur.contains("boolean hasCachedFrame("));

        String frontend = source("GdxFrontendScreen.java");
        assertFalse(frontend.contains("renderCachedLoadingFrame()"));
        assertTrue(frontend.contains("modalBackdropBlur.prepareNextPass(viewport, batch)"));
        assertTrue(frontend.contains("modalBackdropBlur.blurPresentedScene(viewport, batch, nestedFrontendModal)"));

        String shell = source("GdxApplicationShell.java");
        assertTrue(shell.contains("switch (pending.handoffStep++)"));
        assertTrue(shell.contains("if (!pending.creationComplete)"));
    }

    @Test
    void languageSelectionSchedulesAnAtlasReplacementBeforeUpdatingPreferences()
            throws Exception {
        String frontend = source("GdxFrontendScreen.java");
        String select = method(frontend, "private void selectLanguageOption(",
                "private void selectServerHistoryOption(");
        String commit = method(frontend, "private void installRefreshedFonts(",
                "private void fontRefreshFailed(");

        assertTrue(select.contains("fontRefresh.replace("));
        assertTrue(select.contains("captureFrontendModalInput()"));
        assertFalse(select.contains("rebuildFonts("));
        assertFalse(select.contains("languageChanged.accept("));
        assertTrue(commit.contains("languageChanged.accept(language)"));
        assertTrue(commit.contains("preferences.saveDeferred()"));
        assertTrue(frontend.contains("pendingLanguage != null || lobbyLoadingOverlayVisible()"));
    }

    @Test
    void chatMediaDecodesOffThreadAndKeepsOneStreamingGifTexture()
            throws Exception {
        String gallery = source("PokerImageGalleryBrowser.java");
        String frontend = source("GdxFrontendScreen.java");
        String prepared = source("GdxPreparedChatMedia.java");
        String streaming = source("StreamingGifTextureAnimation.java");

        assertTrue(gallery.contains("executor.submit(() -> loadPreview("));
        assertTrue(gallery.contains("executor.setRemoveOnCancelPolicy(true)"));
        assertTrue(gallery.contains("worker.execute(() -> download("));
        assertTrue(frontend.contains("GdxPreparedChatMedia.prepareAsync("));
        assertFalse(gallery.contains("GifTextureAnimation.load("));
        assertFalse(frontend.contains("GifTextureAnimation.load("));
        assertTrue(prepared.contains(
                "StreamingGifTextureAnimation.prepareLooping("));
        assertTrue(prepared.contains("new Pixmap(data, 0, data.length)"));
        assertTrue(prepared.contains("}, PREPARATION_EXECUTOR);"));
        assertTrue(streaming.contains(
                "texture = new Texture(uploadPixmap, mipMaps);"));
        assertTrue(streaming.contains(
                "Gdx.gl.glGenerateMipmap(GL20.GL_TEXTURE_2D);"));
    }

    @Test
    void shuffleWindowHasDepthAndOrdinaryTwoDimensionalClearsOnlyColour()
            throws Exception {
        String launcher = source("GdxLauncher.java");
        String table = source("CoronaPokerGdxTable.java");
        String blur = source("GdxModalBackdropBlur.java");

        assertTrue(launcher.contains(
                "config.setBackBufferConfig(8, 8, 8, 8, 24, 0,"));
        assertFalse(table.contains(
                "ScreenUtils.clear(BACKGROUND_BOTTOM, true)"));
        assertFalse(blur.contains("ScreenUtils.clear(clearColor, true)"));
    }

    private static String source(String file) throws Exception {
        return Files.readString(Path.of("src/main/java/com/tonikelope/"
                + "coronapoker/gdx/" + file), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
    }

    private static String method(String source, String startMarker,
            String endMarker) {
        int start = source.indexOf(startMarker);
        int end = source.indexOf(endMarker, start + startMarker.length());
        assertTrue(start >= 0 && end > start, startMarker);
        return source.substring(start, end);
    }
}
