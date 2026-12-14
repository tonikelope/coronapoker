/*
 * Copyright (C) 2020-2026 tonikelope
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.Texture.TextureFilter;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.Disposable;
import java.awt.AlphaComposite;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageInputStreamImpl;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Memory-bounded desktop GIF player for long in-table cinematics.
 *
 * <p>Decoding and GIF disposal/compositing run outside the render thread. The
 * render thread owns one reusable GPU texture and uploads only the newest frame
 * whose presentation time has arrived. This avoids both a visible first-frame
 * stall and the hundreds of megabytes required by one texture per frame.</p>
 */
final class StreamingGifTextureAnimation implements Disposable {

    static final int DECODED_FRAME_BUFFER = 6;
    private final BlockingQueue<CpuFrame> decoded =
            new ArrayBlockingQueue<>(DECODED_FRAME_BUFFER);
    private final Thread decoderThread;
    private volatile boolean disposed;
    private volatile Throwable failure;
    private volatile int decodedWidth;
    private volatile int decodedHeight;
    private final boolean looping;
    private final boolean mipMaps;
    private volatile long durationMs;
    private volatile boolean decodingFinished;
    private Texture texture;
    /** Render-thread staging surface reused for every frame of this GIF. */
    private Pixmap uploadPixmap;
    private int textureWidth;
    private int textureHeight;

    private StreamingGifTextureAnimation(DataSource source, String label,
            int maxWidth) {
        this(source, label, maxWidth, false, null, false);
    }

    private StreamingGifTextureAnimation(DataSource source, String label,
            int maxWidth, boolean looping, GifTiming timing,
            boolean mipMaps) {
        this(source, label, maxWidth, looping, timing, mipMaps, null);
    }

    private StreamingGifTextureAnimation(DataSource source, String label,
            int maxWidth, boolean looping, GifTiming timing,
            boolean mipMaps, LoopingPreparation preparation) {
        this.looping = looping;
        this.mipMaps = mipMaps;
        durationMs = timing == null ? 0L : timing.durationMs();
        if (timing != null) {
            decodedWidth = timing.width();
            decodedHeight = timing.height();
        }
        Thread worker = new Thread(() -> {
            try {
                DataSource playbackSource = source;
                GifTiming playbackTiming = timing;
                int playbackMaxWidth = maxWidth;
                if (preparation != null) {
                    if (disposed || Thread.currentThread().isInterrupted()) return;
                    PreparedLooping prepared = preparation.prepare();
                    if (disposed || Thread.currentThread().isInterrupted()) return;
                    playbackSource = () -> byteArrayInput(prepared.data());
                    playbackTiming = prepared.timing();
                    playbackMaxWidth = prepared.maxWidth();
                    decodedWidth = playbackTiming.width();
                    decodedHeight = playbackTiming.height();
                    durationMs = playbackTiming.durationMs();
                }
                FrameSize outputSize = playbackTiming == null
                        ? null : playbackTiming.size();
                int frameCount = playbackTiming == null
                        ? -1 : playbackTiming.frameEndMs().length;
                long cycleOffset = 0L;
                long cycleDuration = playbackTiming == null
                        ? 0L : playbackTiming.durationMs();
                do {
                    long currentOffset = cycleOffset;
                    decode(playbackSource, label, playbackMaxWidth, frameCount,
                            outputSize, frame -> {
                        if (disposed) return;
                        decodedWidth = frame.width();
                        decodedHeight = frame.height();
                        try {
                            long shiftedStart = frame.startMs()
                                    + currentOffset;
                            long shiftedEnd = frame.endMs()
                                    + currentOffset;
                            // A looping animation owns one stable authored
                            // duration. Growing it to the absolute end of each
                            // decoded cycle made the next offset progress as
                            // D, 3D, 7D... and left increasingly long frozen
                            // gaps between otherwise valid recovery frames.
                            if (!looping) {
                                durationMs = Math.max(durationMs, shiftedEnd);
                            }
                            decoded.put(new CpuFrame(frame.width(),
                                    frame.height(), shiftedStart, shiftedEnd,
                                    frame.rgba()));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }, () -> disposed
                            || Thread.currentThread().isInterrupted());
                    cycleOffset = nextLoopStart(cycleOffset,
                            cycleDuration);
                } while (looping && cycleDuration > 0L && !disposed
                        && !Thread.currentThread().isInterrupted());
                decodingFinished = !looping && !disposed;
            } catch (Throwable problem) {
                if (!disposed) failure = problem;
            }
        }, "coronapoker-gdx-gif-" + sanitizeThreadLabel(label));
        worker.setDaemon(true);
        decoderThread = worker;
        worker.start();
    }

    static long nextLoopStart(long currentOffset, long cycleDuration) {
        if (cycleDuration <= 0L) return currentOffset;
        return Math.addExact(currentOffset, cycleDuration);
    }

    static StreamingGifTextureAnimation load(String path, int maxWidth)
            throws IOException {
        Objects.requireNonNull(path, "path");
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth <= 0");
        FileHandle handle = Gdx.files.internal(path);
        if (!handle.exists()) throw new IOException("Missing GIF " + path);
        return new StreamingGifTextureAnimation(() -> {
            try {
                return byteArrayInput(handle.readBytes());
            } catch (RuntimeException problem) {
                throw new IOException("Could not read GIF " + path, problem);
            }
        }, path, maxWidth);
    }

    static StreamingGifTextureAnimation load(Path path, int maxWidth)
            throws IOException {
        Objects.requireNonNull(path, "path");
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth <= 0");
        if (!Files.isRegularFile(path)) {
            throw new IOException("Missing external GIF " + path);
        }
        return new StreamingGifTextureAnimation(
                () -> byteArrayInput(Files.readAllBytes(path)), path.toString(), maxWidth);
    }

    static StreamingGifTextureAnimation loadDeferred(DataSource source,
            String label, int maxWidth) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(label, "label");
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth <= 0");
        return new StreamingGifTextureAnimation(source, label, maxWidth);
    }

    static StreamingGifTextureAnimation load(byte[] data, String label,
            int maxWidth) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(label, "label");
        if (maxWidth <= 0) throw new IllegalArgumentException("maxWidth <= 0");
        return new StreamingGifTextureAnimation(() -> byteArrayInput(data), label, maxWidth);
    }

    /** Inspects an unprepared loop on the same worker that decodes its frames. */
    static StreamingGifTextureAnimation loadLoopingDeferred(
            LoopingPreparation preparation, String label) {
        return new StreamingGifTextureAnimation(null, label, 0, true, null,
                false, Objects.requireNonNull(preparation, "preparation"));
    }

    static PreparedLooping prepareLooping(String path, int maxWidth)
            throws IOException {
        FileHandle handle = Gdx.files.internal(path);
        if (!handle.exists()) throw new IOException("Missing GIF " + path);
        return prepareLooping(handle.readBytes(), path, maxWidth);
    }

    static StreamingGifTextureAnimation loadLooping(byte[] data, String label,
            int maxWidth) throws IOException {
        return loadLooping(prepareLooping(data, label, maxWidth));
    }

    static PreparedLooping prepareLooping(byte[] data, String label,
            int maxWidth) throws IOException {
        return new PreparedLooping(data, label, maxWidth, inspect(data, label, maxWidth));
    }

    static StreamingGifTextureAnimation loadLooping(Path path, int maxWidth)
            throws IOException {
        return loadLooping(prepareLooping(path, maxWidth));
    }

    static PreparedLooping prepareLooping(Path path, int maxWidth)
            throws IOException {
        return prepareLooping(Files.readAllBytes(path), path.toString(), maxWidth);
    }

    static StreamingGifTextureAnimation loadLooping(
            PreparedLooping prepared) {
        Objects.requireNonNull(prepared, "prepared");
        return new StreamingGifTextureAnimation(() -> byteArrayInput(prepared.data),
                prepared.label, prepared.maxWidth, true, prepared.timing, false);
    }

    /** Starts a chat GIF prepared at its original size for streaming. */
    static StreamingGifTextureAnimation loadLoopingMipmapped(
            PreparedLooping prepared, FrameSize size) {
        GifTiming original = prepared.timing();
        GifTiming output = new GifTiming(size.width(), size.height(),
                original.frameEndMs(), original.durationMs());
        return new StreamingGifTextureAnimation(() -> byteArrayInput(prepared.data()),
                prepared.label(), size.width(), true, output, true);
    }

    /**
     * Render-thread handoff between adjacent clips. The old player can now be
     * disposed without clearing the last image or reallocating its GL storage.
     */
    void takeDisplayFrom(StreamingGifTextureAnimation previous) {
        if (previous == null || previous.texture == null || previous.mipMaps != mipMaps) return;
        if (disposed || texture != null || uploadPixmap != null) {
            throw new IllegalStateException("Only a new player can take over a display");
        }
        texture = previous.texture;
        textureWidth = previous.textureWidth;
        textureHeight = previous.textureHeight;
        uploadPixmap = previous.uploadPixmap;
        previous.texture = null;
        previous.uploadPixmap = null;
    }

    /** An in-progress decoder reports the end of its queue, not the end of the clip. */
    float finalDurationSeconds() {
        return decodingFinished ? durationSeconds() : Float.POSITIVE_INFINITY;
    }

    /** Returns the current frame, or {@code null} while the first one decodes. */
    Texture frameAt(float elapsedSeconds) {
        if (disposed) return null;
        CpuFrame due = decodedFrameAt(elapsedSeconds);
        if (due != null) upload(due);
        return texture;
    }

    /** Returns the newest decoded frame due on the requested timeline. */
    CpuFrame decodedFrameAt(float elapsedSeconds) {
        if (disposed) return null;
        long elapsedMs = Math.max(0L, Math.round(elapsedSeconds * 1000f));
        CpuFrame due = null;
        while (true) {
            CpuFrame candidate = decoded.peek();
            if (candidate == null || candidate.startMs() > elapsedMs) {
                break;
            }
            due = decoded.poll();
        }
        return due;
    }

    boolean failed() {
        return failure != null;
    }

    Throwable failure() {
        return failure;
    }

    int width() {
        return decodedWidth;
    }

    int height() {
        return decodedHeight;
    }

    float durationSeconds() {
        return durationMs / 1000f;
    }

    /**
     * Reports completion only after the decoder has discovered the real end
     * of a non-looping GIF and the render thread has consumed every due frame.
     * Streaming animations deliberately do not inspect the complete file on
     * the render thread, so their duration starts at zero and grows while the
     * worker decodes them.
     */
    boolean playbackComplete(float elapsedSeconds) {
        if (failure != null) return true;
        return decodingFinished && decoded.isEmpty()
                && Math.max(0L, Math.round(elapsedSeconds * 1000f))
                >= durationMs;
    }

    private void upload(CpuFrame frame) {
        upload(frame.width(), frame.height(), ByteBuffer.wrap(frame.rgba()));
    }

    private void upload(int width, int height, ByteBuffer source) {
        if (uploadPixmap == null || uploadPixmap.getWidth() != width
                || uploadPixmap.getHeight() != height) {
            if (uploadPixmap != null) uploadPixmap.dispose();
            uploadPixmap = new Pixmap(width, height,
                    Pixmap.Format.RGBA8888);
        }
        ByteBuffer pixels = uploadPixmap.getPixels();
        pixels.clear();
        // ARGB conversion happens on the decoder thread. Keep the render
        // thread to one contiguous native-buffer copy plus one texture upload
        // and retain the native staging surface between frames.
        pixels.put(source);
        pixels.flip();
        if (texture == null || textureWidth != width
                || textureHeight != height) {
            if (texture != null) texture.dispose();
            // Long cinematics stay close to their native size. A single
            // linear texture is sharper and dramatically smaller than a
            // full mipmapped texture for every GIF frame.
            texture = new Texture(uploadPixmap, mipMaps);
            texture.setFilter(mipMaps ? TextureFilter.MipMapLinearLinear
                    : TextureFilter.Linear, TextureFilter.Linear);
            textureWidth = width;
            textureHeight = height;
        } else {
            texture.draw(uploadPixmap, 0, 0);
            if (mipMaps) {
                texture.bind();
                Gdx.gl.glGenerateMipmap(GL20.GL_TEXTURE_2D);
            }
        }
    }

    @Override
    public void dispose() {
        if (disposed) return;
        disposed = true;
        decoderThread.interrupt();
        decoded.clear();
        if (texture != null) {
            texture.dispose();
            texture = null;
        }
        if (uploadPixmap != null) {
            uploadPixmap.dispose();
            uploadPixmap = null;
        }
    }

    static void decode(byte[] data, String label, int maxWidth,
            Consumer<CpuFrame> consumer, BooleanSupplier cancelled)
            throws IOException {
        decode(() -> byteArrayInput(data), label, maxWidth, -1, null, consumer, cancelled);
    }

    /** Gives the GIF reader random access directly to the bytes already in memory. */
    static ImageInputStream byteArrayInput(byte[] data) {
        return new ImageInputStreamImpl() {
            @Override
            public int read() throws IOException {
                checkClosed();
                bitOffset = 0;
                if (streamPos >= data.length) return -1;
                return data[(int) streamPos++] & 0xff;
            }

            @Override
            public int read(byte[] destination, int offset, int length) throws IOException {
                checkClosed();
                Objects.checkFromIndexSize(offset, length, destination.length);
                bitOffset = 0;
                if (length == 0) return 0;
                if (streamPos >= data.length) return -1;
                int count = Math.min(length, data.length - (int) streamPos);
                System.arraycopy(data, (int) streamPos, destination, offset, count);
                streamPos += count;
                return count;
            }

            @Override
            public long length() {
                return data.length;
            }
        };
    }

    static ImageInputStream progressiveInput(InputStream input) {
        return new MemoryCacheImageInputStream(input) {
            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    input.close();
                }
            }
        };
    }

    private static void decode(DataSource source, String label, int maxWidth,
            int knownFrameCount, FrameSize outputSize,
            Consumer<CpuFrame> consumer, BooleanSupplier cancelled)
            throws IOException {
        Objects.requireNonNull(consumer, "consumer");
        Objects.requireNonNull(cancelled, "cancelled");
        try (ImageInputStream imageInput = source.open()) {
            Iterator<ImageReader> readers =
                    ImageIO.getImageReadersByFormatName("gif");
            if (!readers.hasNext()) throw new IOException("No GIF reader available");
            ImageReader reader = readers.next();
            try {
                reader.setInput(imageInput, false, false);

                int logicalWidth = 0;
                int logicalHeight = 0;
                IIOMetadata streamMetadata = reader.getStreamMetadata();
                if (streamMetadata != null) {
                    Node root = streamMetadata.getAsTree(
                            "javax_imageio_gif_stream_1.0");
                    for (Node child = root.getFirstChild(); child != null;
                            child = child.getNextSibling()) {
                        if ("LogicalScreenDescriptor".equals(
                                child.getNodeName())) {
                            logicalWidth = intAttribute(child,
                                    "logicalScreenWidth", 0);
                            logicalHeight = intAttribute(child,
                                    "logicalScreenHeight", 0);
                        }
                    }
                }
                // Valid GIFs carry their canvas size in stream metadata. Avoid
                // scanning every image descriptor before producing frame zero;
                // this materially reduces time-to-first-frame for long GIFs.
                if (logicalWidth <= 0 || logicalHeight <= 0) {
                    logicalWidth = reader.getWidth(0);
                    logicalHeight = reader.getHeight(0);
                }

                FrameSize size = outputSize != null ? outputSize
                        : new FrameSize(logicalWidth, logicalHeight)
                                .fitWithin(maxWidth, Integer.MAX_VALUE);
                int outputWidth = size.width();
                int outputHeight = size.height();
                BufferedImage canvas = new BufferedImage(logicalWidth,
                        logicalHeight, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = canvas.createGraphics();
                BufferedImage restore = null;
                int[] argbScratch = null;
                long elapsed = 0L;
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_RENDERING,
                            RenderingHints.VALUE_RENDER_QUALITY);
                    // When no timeline was prepared, find the GIF trailer
                    // in playback order so the first frame can appear immediately.
                    for (int i = 0; knownFrameCount < 1 || i < knownFrameCount; i++) {
                        if (cancelled.getAsBoolean()) return;
                        IIOMetadata imageMetadata;
                        try {
                            imageMetadata = reader.getImageMetadata(i);
                        } catch (IndexOutOfBoundsException end) {
                            if (i == 0 || knownFrameCount > 0) {
                                throw new IOException("Missing GIF frame " + i + ": " + label, end);
                            }
                            break;
                        }
                        FrameMetadata metadata = readFrameMetadata(imageMetadata);
                        BufferedImage raw = reader.read(i);
                        if ("restoreToPrevious".equals(
                                metadata.disposal())) {
                            restore = copy(canvas);
                        }
                        graphics.drawImage(raw, metadata.left(),
                                metadata.top(), null);
                        long frameStart = elapsed;
                        elapsed += metadata.delayMs();
                        BufferedImage output = scale(canvas, outputWidth, outputHeight);
                        argbScratch = output.getRGB(0, 0, outputWidth,
                                outputHeight, argbScratch, 0, outputWidth);
                        consumer.accept(new CpuFrame(outputWidth, outputHeight,
                                frameStart, elapsed, toRgba(argbScratch)));

                        if ("restoreToBackgroundColor".equals(
                                metadata.disposal())) {
                            clear(graphics, metadata.left(), metadata.top(),
                                    raw.getWidth(), raw.getHeight());
                        } else if ("restoreToPrevious".equals(
                                metadata.disposal())
                                && restore != null) {
                            clear(graphics, 0, 0, logicalWidth, logicalHeight);
                            graphics.drawImage(restore, 0, 0, null);
                        }
                    }
                } finally {
                    graphics.dispose();
                }
            } finally {
                reader.dispose();
            }
        }
    }

    static GifTiming inspect(byte[] data, String label, int maxWidth)
            throws IOException {
        try (ImageInputStream imageInput = byteArrayInput(data)) {
            Iterator<ImageReader> readers =
                    ImageIO.getImageReadersByFormatName("gif");
            if (!readers.hasNext()) throw new IOException("No GIF reader available");
            ImageReader reader = readers.next();
            try {
                reader.setInput(imageInput, false, false);
                int count = reader.getNumImages(true);
                if (count <= 0) throw new IOException("GIF without frames: " + label);
                int logicalWidth = 0;
                int logicalHeight = 0;
                IIOMetadata streamMetadata = reader.getStreamMetadata();
                if (streamMetadata != null) {
                    Node root = streamMetadata.getAsTree(
                            "javax_imageio_gif_stream_1.0");
                    for (Node child = root.getFirstChild(); child != null;
                            child = child.getNextSibling()) {
                        if ("LogicalScreenDescriptor".equals(
                                child.getNodeName())) {
                            logicalWidth = intAttribute(child,
                                    "logicalScreenWidth", 0);
                            logicalHeight = intAttribute(child,
                                    "logicalScreenHeight", 0);
                        }
                    }
                }
                if (logicalWidth <= 0 || logicalHeight <= 0) {
                    logicalWidth = reader.getWidth(0);
                    logicalHeight = reader.getHeight(0);
                }
                FrameSize size = new FrameSize(logicalWidth, logicalHeight)
                        .fitWithin(maxWidth, Integer.MAX_VALUE);
                long elapsed = 0L;
                long[] frameEnds = new long[count];
                for (int frame = 0; frame < count; frame++) {
                    elapsed += readFrameMetadata(
                            reader.getImageMetadata(frame)).delayMs();
                    frameEnds[frame] = elapsed;
                }
                return new GifTiming(size.width(), size.height(), frameEnds,
                        elapsed);
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage scale(BufferedImage source, int width,
            int height) {
        if (source.getWidth() == width && source.getHeight() == height) {
            return source;
        }
        BufferedImage scaled = new BufferedImage(width, height,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING,
                    RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return scaled;
    }

    private static FrameMetadata readFrameMetadata(IIOMetadata metadata) {
        int left = 0;
        int top = 0;
        long delayMs = 100L;
        String disposal = "none";
        Node root = metadata.getAsTree("javax_imageio_gif_image_1.0");
        for (Node child = root.getFirstChild(); child != null;
                child = child.getNextSibling()) {
            if ("ImageDescriptor".equals(child.getNodeName())) {
                left = intAttribute(child, "imageLeftPosition", 0);
                top = intAttribute(child, "imageTopPosition", 0);
            } else if ("GraphicControlExtension".equals(
                    child.getNodeName())) {
                int centiseconds = intAttribute(child, "delayTime", 10);
                delayMs = centiseconds <= 1
                        ? 100L : centiseconds * 10L;
                NamedNodeMap attributes = child.getAttributes();
                Node method = attributes == null ? null
                        : attributes.getNamedItem("disposalMethod");
                if (method != null) disposal = method.getNodeValue();
            }
        }
        return new FrameMetadata(left, top, delayMs, disposal);
    }

    private static byte[] toRgba(int[] argb) {
        byte[] rgba = new byte[argb.length * 4];
        int output = 0;
        for (int value : argb) {
            rgba[output++] = (byte) ((value >>> 16) & 0xff);
            rgba[output++] = (byte) ((value >>> 8) & 0xff);
            rgba[output++] = (byte) (value & 0xff);
            rgba[output++] = (byte) ((value >>> 24) & 0xff);
        }
        return rgba;
    }

    private static int intAttribute(Node node, String name, int fallback) {
        NamedNodeMap attributes = node.getAttributes();
        Node value = attributes == null ? null
                : attributes.getNamedItem(name);
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value.getNodeValue());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static BufferedImage copy(BufferedImage source) {
        BufferedImage result = new BufferedImage(source.getWidth(),
                source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private static void clear(Graphics2D graphics, int x, int y, int width,
            int height) {
        Composite previous = graphics.getComposite();
        graphics.setComposite(AlphaComposite.Clear);
        graphics.fillRect(x, y, width, height);
        graphics.setComposite(previous);
    }

    private static String sanitizeThreadLabel(String label) {
        String sanitized = label == null ? "animation"
                : label.replaceAll("[^A-Za-z0-9._-]", "-");
        return sanitized.length() <= 48 ? sanitized
                : sanitized.substring(sanitized.length() - 48);
    }

    @FunctionalInterface
    interface DataSource {

        ImageInputStream open() throws IOException;
    }

    @FunctionalInterface
    interface LoopingPreparation {
        PreparedLooping prepare() throws IOException;
    }

    private record FrameMetadata(int left, int top, long delayMs,
            String disposal) {
    }

    record FrameSize(int width, int height) {

        FrameSize fitWithin(int maxWidth, int maxHeight) {
            if (width <= maxWidth && height <= maxHeight) return this;
            float scale = Math.min(maxWidth / (float) width,
                    maxHeight / (float) height);
            return new FrameSize(
                    Math.max(1, Math.min(maxWidth, Math.round(width * scale))),
                    Math.max(1, Math.min(maxHeight, Math.round(height * scale))));
        }
    }

    record GifTiming(int width, int height, long[] frameEndMs,
            long durationMs) {

        FrameSize size() {
            return new FrameSize(width, height);
        }
    }

    record PreparedLooping(byte[] data, String label, int maxWidth, GifTiming timing) {}

    record CpuFrame(int width, int height, long startMs, long endMs,
            byte[] rgba) {
        CpuFrame {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Invalid GIF frame size");
            }
            if (startMs < 0L || endMs <= startMs) {
                throw new IllegalArgumentException("Invalid GIF frame timing");
            }
            Objects.requireNonNull(rgba, "rgba");
            if (rgba.length != width * height * 4) {
                throw new IllegalArgumentException("Invalid GIF pixel count");
            }
        }
    }
}
