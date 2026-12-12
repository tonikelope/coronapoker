/*
 * Copyright (C) 2020-2026 tonikelope
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.tonikelope.coronapoker.gdx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class StreamingGifTextureAnimationTest {

    @Test
    void gifBytesSupportSeekingAndBitReadsWithoutAnImageIoCache() throws Exception {
        byte[] gif = {0x12, (byte) 0xfe, 0x34, 0x56};
        try (var input = StreamingGifTextureAnimation.byteArrayInput(gif)) {
            assertFalse(input.isCached());
            assertEquals(gif.length, input.length());
            assertEquals(0x12, input.read());
            assertEquals(7L, input.readBits(3));
            assertEquals(3, input.getBitOffset());

            input.seek(1L);
            assertEquals(0, input.getBitOffset());
            byte[] copy = new byte[4];
            assertEquals(3, input.read(copy, 1, 3));
            assertArrayEquals(new byte[]{0, (byte) 0xfe, 0x34, 0x56}, copy);
            assertEquals(0, input.read(copy, 0, 0));
            assertEquals(-1, input.read());
            input.seek(0L);
            assertEquals(0x12, input.read());
        }
    }

    @Test
    void loopingTimelineAdvancesByExactlyOneCycleWithoutFrozenGaps() {
        long cycle = 1_720L;
        long offset = 0L;
        for (int repetition = 1; repetition <= 8; repetition++) {
            offset = StreamingGifTextureAnimation.nextLoopStart(offset,
                    cycle);
            assertEquals(repetition * cycle, offset);
        }
        assertThrows(ArithmeticException.class,
                () -> StreamingGifTextureAnimation.nextLoopStart(
                        Long.MAX_VALUE - 2L, cycle));
    }

    @Test
    void gameOverFramesDecodeIncrementallyWithOriginalTiming()
            throws Exception {
        byte[] data;
        try (InputStream input = getClass().getResourceAsStream(
                "/cinematics/misc/game_over.gif")) {
            assertTrue(input != null, "packaged GAME OVER GIF");
            data = input.readAllBytes();
        }
        AtomicBoolean cancelled = new AtomicBoolean();
        List<StreamingGifTextureAnimation.CpuFrame> frames =
                new ArrayList<>();
        StreamingGifTextureAnimation.decode(data, "game_over.gif", 782,
                frame -> {
                    frames.add(frame);
                    if (frames.size() == 16) cancelled.set(true);
                }, cancelled::get);

        assertEquals(16, frames.size());
        assertEquals(760, frames.get(0).width());
        assertEquals(326, frames.get(0).height());
        assertEquals(0L, frames.get(0).startMs());
        for (int i = 1; i < frames.size(); i++) {
            assertTrue(frames.get(i).startMs()
                    > frames.get(i - 1).startMs());
        }
        assertTrue(frames.stream().allMatch(frame ->
                frame.endMs() > frame.startMs()),
                "every streaming frame must carry its real end time");
        assertFalse(hasVisiblePixel(frames.get(0)),
                "the authored opening frame is black");
        assertTrue(frames.stream().skip(1)
                .anyMatch(StreamingGifTextureAnimationTest::hasVisiblePixel),
                "the incremental decoder must composite visible GIF frames");
    }

    @Test
    void chatGifFitsBothPhysicalPixelLimitsWithoutUpscalingSmallSources()
            throws Exception {
        byte[] data;
        try (InputStream input = getClass().getResourceAsStream(
                "/cinematics/allin/casinoroyale.gif")) {
            assertNotNull(input);
            data = input.readAllBytes();
        }
        var source = StreamingGifTextureAnimation.prepareLooping(
                data, "chat", Integer.MAX_VALUE);
        var original = source.timing().size();
        assertEquals(new StreamingGifTextureAnimation.FrameSize(800, 333),
                original);
        assertEquals(new StreamingGifTextureAnimation.FrameSize(402, 167),
                original.fitWithin(402, 225));
        assertEquals(new StreamingGifTextureAnimation.FrameSize(536, 223),
                original.fitWithin(536, 300));
        assertEquals(new StreamingGifTextureAnimation.FrameSize(64, 225),
                new StreamingGifTextureAnimation.FrameSize(200, 700)
                        .fitWithin(402, 225));
        assertEquals(new StreamingGifTextureAnimation.FrameSize(1, 225),
                new StreamingGifTextureAnimation.FrameSize(2, 900)
                        .fitWithin(402, 225));
        var small = new StreamingGifTextureAnimation.FrameSize(96, 64);
        assertEquals(small, small.fitWithin(402, 225));

        // Reload at a different size using the same inspected source. Reading
        // the CPU queue checks the actual output without a graphics context.
        for (var size : List.of(original.fitWithin(402, 225),
                original.fitWithin(536, 300))) {
            var animation = StreamingGifTextureAnimation.loadLoopingMipmapped(
                    source, size);
            try {
                long deadline = System.nanoTime() + 5_000_000_000L;
                var frame = animation.decodedFrameAt(0f);
                while (frame == null && !animation.failed()
                        && System.nanoTime() - deadline < 0L) {
                    Thread.sleep(5L);
                    frame = animation.decodedFrameAt(0f);
                }
                assertNotNull(frame, () -> String.valueOf(animation.failure()));
                assertEquals(size.width(), frame.width());
                assertEquals(size.height(), frame.height());
                assertEquals(size.width() * size.height() * 4, frame.rgba().length);
            } finally {
                animation.dispose();
            }
        }
    }

    @Test
    void downloadedGifCanPrepareItsLoopAwayFromTheRenderThread()
            throws Exception {
        byte[] data;
        try (InputStream input = getClass().getResourceAsStream(
                "/cinematics/misc/game_over.gif")) {
            assertTrue(input != null, "packaged GIF fixture");
            data = input.readAllBytes();
        }

        StreamingGifTextureAnimation.PreparedLooping prepared =
                StreamingGifTextureAnimation.prepareLooping(
                        data, "chat-fixture.gif", 360);
        assertEquals(360, prepared.timing().width());
        StreamingGifTextureAnimation animation =
                StreamingGifTextureAnimation.loadLooping(prepared);
        try {
            assertEquals(360, animation.width());
            assertTrue(animation.height() > 0);
            assertTrue(animation.durationSeconds() > 0f);
        } finally {
            animation.dispose();
        }
    }

    @Test
    void unpreparedLoopReadsOnItsDecoderAndStartsAtFrameZero() throws Exception {
        byte[] gif;
        try (var bytes = new ByteArrayOutputStream()) {
            assertTrue(ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB),
                    "gif", bytes));
            gif = bytes.toByteArray();
        }
        Thread invokingThread = Thread.currentThread();
        CountDownLatch allowPreparation = new CountDownLatch(1);
        var animation = StreamingGifTextureAnimation.loadLoopingDeferred(() -> {
            if (Thread.currentThread() == invokingThread) {
                throw new IOException("GIF opened on the invoking thread");
            }
            try {
                if (!allowPreparation.await(3, TimeUnit.SECONDS)) {
                    throw new IOException("Test did not release GIF preparation");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
            return StreamingGifTextureAnimation.prepareLooping(gif, "deferred", 2);
        }, "deferred");
        try {
            assertEquals(0f, animation.durationSeconds());
            allowPreparation.countDown();
            StreamingGifTextureAnimation.CpuFrame first = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (first == null && !animation.failed() && System.nanoTime() < deadline) {
                first = animation.decodedFrameAt(0f);
                if (first == null) Thread.sleep(5L);
            }
            assertNotNull(first, () -> String.valueOf(animation.failure()));
            assertEquals(0L, first.startMs());
            assertEquals(2, first.width());
            assertTrue(animation.durationSeconds() > 0f);
        } finally {
            animation.dispose();
        }
    }

    @Test
    void iwtsthStreamingGifCannotFinishBeforeItsFirstVisibleFrame()
            throws Exception {
        byte[] gif;
        try (InputStream input = getClass().getResourceAsStream(
                "/cinematics/misc/iwtsth.gif")) {
            assertNotNull(input, "packaged IWTSTH GIF");
            gif = input.readAllBytes();
        }
        StreamingGifTextureAnimation animation =
                StreamingGifTextureAnimation.load(gif, "iwtsth.gif", 563);
        try {
            StreamingGifTextureAnimation.CpuFrame first = null;
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (first == null && System.nanoTime() < deadline) {
                first = animation.decodedFrameAt(0f);
                if (first == null) Thread.sleep(5L);
            }

            assertNotNull(first, "the packaged IWTSTH GIF must decode frame zero");
            assertTrue(animation.durationSeconds() > 0f,
                    "streaming decode must publish discovered frame timing");
            assertFalse(animation.playbackComplete(0.05f),
                    "IWTSTH must not be disposed at the former 50 ms fallback");
        } finally {
            animation.dispose();
        }
    }

    private static boolean hasVisiblePixel(
            StreamingGifTextureAnimation.CpuFrame frame) {
        int pixelStride = Math.max(1,
                (frame.rgba().length / 4) / 2048);
        for (int i = 0; i < frame.rgba().length; i += pixelStride * 4) {
            int red = frame.rgba()[i] & 0xff;
            int green = frame.rgba()[i + 1] & 0xff;
            int blue = frame.rgba()[i + 2] & 0xff;
            int alpha = frame.rgba()[i + 3] & 0xff;
            if (alpha > 0 && (red > 12 || green > 12 || blue > 12)) {
                return true;
            }
        }
        return false;
    }
}
