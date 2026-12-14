/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.VertexAttribute;
import com.badlogic.gdx.graphics.VertexAttributes.Usage;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.FrameBuffer;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.BufferUtils;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.FloatArray;
import java.nio.IntBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL30C;

/** Thin two-sided plastic shell with depth and a premultiplied resolve. */
final class GdxCardShell implements Disposable {
    private static final int CROP_BLOCK_SIZE = 128;

    enum Resolve { NATIVE, SUPERSAMPLED, CARD_SILHOUETTE }

    static final String CARD_COMPOSITE_FRAGMENT = """
            #ifdef GL_ES
            precision highp float;
            #endif
            varying vec4 v_color;
            varying vec2 v_texCoords;
            uniform sampler2D u_texture;
            // One output pixel in layer UVs, followed by the last valid pixel centre.
            uniform vec4 u_pixelBounds;
            void main() {
                vec2 uv = v_texCoords;
                // Sample inside this output pixel. At 2x, bilinear filtering
                // reaches just the adjacent subtexel on either side of the footprint.
                vec2 offset = 0.41 * u_pixelBounds.xy;
                vec2 lo = max(uv - offset, 0.5 * u_pixelBounds.xy);
                vec2 hi = min(uv + offset, u_pixelBounds.zw);
                vec4 center = texture2D(u_texture, uv);
                vec4 edge = 0.25 * (texture2D(u_texture, lo) + texture2D(u_texture, hi)
                                  + texture2D(u_texture, vec2(lo.x, hi.y)) + texture2D(u_texture, vec2(hi.x, lo.y)));
                // Premultiplied samples carry the mesh colour across a partial edge.
                // Preserve the original artwork wherever its coverage is uniform.
                gl_FragColor = v_color * (abs(edge.a - center.a) < 0.0001 ? center : edge);
            }
            """;

    private record Grid(int columns, int rows, float aspect) { }
    private final Map<Grid, GdxCardContour> contours = new LinkedHashMap<>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Grid, GdxCardContour> eldest) {
            return size() > 12;
        }
    };
    private GdxCardContour contour;
    private final IntBuffer parent = BufferUtils.newIntBuffer(1);
    private final IntBuffer viewport = BufferUtils.newIntBuffer(4);
    private final Matrix4 projection = new Matrix4();
    private final FloatArray vertices = new FloatArray();
    private final FloatArray surfaceSamples = new FloatArray();
    private final Vector3 tangent = new Vector3();
    private final Vector3 normal = new Vector3();
    private final Vector3 point = new Vector3();
    private float[] grid = new float[0];
    private float[] normals = new float[0];
    private int columns;
    private int rows;
    private float halfThickness;
    private Mesh mesh;
    private Mesh faceMesh;
    private GdxCardContour indexedContour;
    private int capacity;
    private FrameBuffer layer;
    private final CompositeBatches composites;
    private final boolean ownsComposites;
    private int multisampleTarget;
    private int multisampleColour;
    private int multisampleDepth;
    private int multisampleSamples;
    private int reportedSamples = -1;
    private boolean previousMultisample;
    private boolean grouping;
    private boolean groupHasCards;
    private float groupWidth;
    private float groupHeight;
    private final int requestedSamples;
    private final Resolve resolve;
    private int nativeWidth;
    private int nativeHeight;
    private int regionX, regionY, regionWidth, regionHeight;
    private int resolutionScale = 1;
    private boolean supersamplingAllowed = true;
    GdxCardPickMesh pickTarget;

    GdxCardShell(int requestedSamples, Resolve resolve) {
        this(requestedSamples, resolve, null);
    }

    GdxCardShell(int requestedSamples, Resolve resolve, CompositeBatches shared) {
        this.requestedSamples = Math.max(0, requestedSamples);
        this.resolve = resolve;
        ownsComposites = shared == null;
        composites = ownsComposites ? new CompositeBatches() : shared;
    }

    /** Each layer submits one quad at a time on the same render thread. */
    static final class CompositeBatches implements Disposable {
        private SpriteBatch regular;
        private SpriteBatch cards;
        private ShaderProgram silhouette;

        SpriteBatch batch(Resolve resolve) {
            if (resolve == Resolve.CARD_SILHOUETTE) {
                if (cards == null) {
                    ShaderProgram program = new ShaderProgram(CoronaPokerGdxTable.CARD_VERTEX_SHADER, CARD_COMPOSITE_FRAGMENT);
                    if (!program.isCompiled()) {
                        String log = program.getLog();
                        program.dispose();
                        throw new IllegalStateException("Card silhouette shader: " + log);
                    }
                    silhouette = program;
                    cards = premultiplied(new SpriteBatch(1, program));
                }
                return cards;
            }
            if (regular == null) regular = premultiplied(new SpriteBatch(1));
            return regular;
        }

        private static SpriteBatch premultiplied(SpriteBatch batch) {
            batch.setBlendFunctionSeparate(GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA,
                    GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA);
            return batch;
        }

        @Override public void dispose() {
            if (regular != null) regular.dispose();
            if (cards != null) cards.dispose();
            if (silhouette != null) silhouette.dispose();
        }
    }

    void prepare(int cols, int strips, float aspect) {
        Grid key = new Grid(cols, strips, aspect);
        if (contours.containsKey(key)) return;
        GdxCardContour prepared = new GdxCardContour(cols, strips, aspect);
        contours.put(key, prepared);
        int length = (cols + 1) * (strips + 1) * 3;
        if (grid.length < length) {
            grid = new float[length]; normals = new float[length];
        }
        int count = prepared.rim.size * 3;
        if (prepared.faceIndices != null) ensureFaceMesh(prepared);
        else count = Math.max(count, prepared.faceSamples.length);
        vertices.ensureCapacity(count * 9);
        surfaceSamples.ensureCapacity(Math.max(0, prepared.sampleUvs.size * 9 - surfaceSamples.size));
        ensureMesh(count);
    }

    void beginPair() {
        grouping = true;
        groupHasCards = false;
    }

    void beginPair(int x, int y, int width, int height) {
        regionX = x;
        regionY = y;
        regionWidth = width;
        regionHeight = height;
        beginPair();
    }

    void endPair() {
        endPair(1f);
    }

    void endPair(float opacity) {
        grouping = false;
        if (groupHasCards) composite(groupWidth, groupHeight, opacity);
        groupHasCards = false;
    }

    void flushPair() {
        if (groupHasCards) composite(groupWidth, groupHeight, 1f);
        groupHasCards = false;
    }

    void render(ShaderProgram shader, FloatArray source, int cols, int strips,
            int material, Texture top, Texture bottom, float thickness, float aspect,
            float worldWidth, float worldHeight, boolean resolveColour, boolean clearPreviousDepth) {
        columns = cols;
        rows = strips;
        halfThickness = thickness * 0.5f;
        captureSurface(source);
        contour = contours.computeIfAbsent(new Grid(cols, strips, aspect),
                key -> new GdxCardContour(key.columns(), key.rows(), key.aspect()));
        sampleSurface();
        renderLayer(() -> {
            GL20 gl = Gdx.gl;
            bottom.bind(1);
            top.bind(0);
            shader.bind();
            gl.glEnable(GL20.GL_CULL_FACE);
            gl.glCullFace(GL20.GL_BACK);
            // Resolve the geometry of each opacity group before blending it
            // with the table and any cards already drawn beneath it.
            if (contour.faceIndices != null) {
                ensureFaceMesh(contour);
                faceMesh.setVertices(surfaceSamples.items, 0, surfaceSamples.size);
                if (pickTarget != null) pickTarget.setFaces(surfaceSamples.items, contour.faceIndices);
            } else if (pickTarget != null) {
                pickTarget.triangles.clear();
            }
            for (int side = 0; side < 2; side++) {
                shader.setUniformi("u_cardSide", side);
                shader.setUniformf("u_printedFrameScale", GdxPrintedCardFrame.supports(side == 0 ? top : bottom)
                        ? (float) resolutionScale : 0f);
                if (contour.faceIndices != null) {
                    int count = contour.faceSamples.length;
                    faceMesh.render(shader, GL20.GL_TRIANGLES, side * count, count);
                } else {
                    vertices.clear();
                    for (int vertex = 0; vertex < contour.faceSamples.length; vertex++) {
                        int at = vertex;
                        if (side == 1) at += vertex % 3 == 1 ? 1 : vertex % 3 == 2 ? -1 : 0;
                        appendSurfaceVertex(contour.faceSamples[at], side);
                    }
                    if (pickTarget != null) pickTarget.append(vertices);
                    draw(shader);
                }
            }
            gl.glDisable(GL20.GL_CULL_FACE);
            vertices.clear();
            for (int edge = 0; edge < contour.rim.size / 2; edge++) {
                rimVertex(edge, 0);
                rimVertex(edge, 1);
                rimVertex(edge + 1, 0);
                rimVertex(edge + 1, 0);
                rimVertex(edge, 1);
                rimVertex(edge + 1, 1);
            }
            shader.setUniformi("u_material", 5);
            draw(shader);
            shader.setUniformi("u_material", material);
            shader.setUniformi("u_cardSide", 0);
        }, worldWidth, worldHeight, null, resolveColour, clearPreviousDepth);
    }

    void renderSolid(ShaderProgram shader, FloatArray geometry, float worldWidth, float worldHeight,
            Rectangle clip) {
        renderLayer(() -> {
            Gdx.gl.glDisable(GL20.GL_CULL_FACE);
            shader.bind();
            draw(shader, geometry);
        }, worldWidth, worldHeight, clip);
    }

    /** One depth target and one MSAA resolve for the whole pot, not per chip. */
    void renderSolids(ShaderProgram shader, FloatArray[] geometry, Texture[] textures,
            float worldWidth, float worldHeight) {
        renderLayer(() -> drawSolids(shader, geometry, textures), worldWidth, worldHeight);
    }

    void drawSolids(ShaderProgram shader, FloatArray[] geometry, Texture[] textures) {
        Gdx.gl.glDisable(GL20.GL_CULL_FACE);
        shader.bind();
        for (int i = 0; i < geometry.length; i++) {
            if (geometry[i].isEmpty()) continue;
            textures[i].bind(0);
            draw(shader, geometry[i]);
        }
    }

    int targetWidth() { return layer.getWidth(); }
    int targetHeight() { return layer.getHeight(); }

    void renderLayer(Runnable drawing, float worldWidth, float worldHeight) {
        renderLayer(drawing, worldWidth, worldHeight, null);
    }

    void renderLayer(Runnable drawing, float worldWidth, float worldHeight, Rectangle clip) {
        renderLayer(drawing, worldWidth, worldHeight, clip, true, false);
    }

    private void renderLayer(Runnable drawing, float worldWidth, float worldHeight,
            Rectangle clip, boolean resolveColour, boolean clearPreviousDepth) {
        GL20 gl = Gdx.gl;
        gl.glGetIntegerv(GL20.GL_FRAMEBUFFER_BINDING, parent);
        gl.glGetIntegerv(GL20.GL_VIEWPORT, viewport);
        int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
        // This shell retains its full-size backing store and its original projection.
        // Clip only when both targets share the same screen pixel grid.
        boolean clipped = clip != null && !grouping && regionWidth == 0
                && viewport.get(0) == 0 && viewport.get(1) == 0
                && viewport.get(2) == w && viewport.get(3) == h
                && !GL11C.glIsEnabled(GL20.GL_SCISSOR_TEST);
        int x = clipped ? (int) clip.x : 0, y = clipped ? (int) clip.y : 0;
        boolean restoreScissor = false;
        try {
            ensureLayer(w, h);
            layer.begin();
            if (regionWidth > 0) {
                // Offset the original screen projection into the small target
                // while retaining the exact screen pixel grid.
                gl.glViewport(-regionX * resolutionScale, -regionY * resolutionScale,
                        w * resolutionScale, h * resolutionScale);
            }
            previousMultisample = GL11C.glIsEnabled(GL13C.GL_MULTISAMPLE);
            if (multisampleTarget != 0) {
                GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, multisampleTarget);
                GL11C.glEnable(GL13C.GL_MULTISAMPLE);
            }
            int x0 = x * resolutionScale, y0 = y * resolutionScale;
            int resolveWidth = layer.getWidth(), resolveHeight = layer.getHeight();
            boolean restrict = clipped;
            if (clipped) {
                resolveWidth = (int) clip.width * resolutionScale;
                resolveHeight = (int) clip.height * resolutionScale;
            } else if (regionWidth > 0) {
                // The backing store keeps its high-water size. Clear and
                // resolve only the part sampled by this composition, plus
                // the border needed by a linear resolve texture.
                int usedWidth = Math.min(resolveWidth, regionWidth * resolutionScale + 2);
                int usedHeight = Math.min(resolveHeight, regionHeight * resolutionScale + 2);
                if (2L * usedWidth * usedHeight <= (long) resolveWidth * resolveHeight
                        && !GL11C.glIsEnabled(GL20.GL_SCISSOR_TEST)) {
                    resolveWidth = usedWidth;
                    resolveHeight = usedHeight;
                    restrict = true;
                }
            }
            if (restrict) {
                gl.glEnable(GL20.GL_SCISSOR_TEST);
                restoreScissor = true;
                gl.glScissor(x0, y0, resolveWidth, resolveHeight);
            }
            gl.glDepthMask(true);
            gl.glClearColor(0f, 0f, 0f, 0f);
            if (!grouping || !groupHasCards) {
                gl.glClear(GL20.GL_COLOR_BUFFER_BIT | GL20.GL_DEPTH_BUFFER_BIT);
            } else if (clearPreviousDepth) {
                // Keep the dimmed sheet's colour while letting the opaque
                // sheet cover it without changing either mesh's height.
                gl.glClear(GL20.GL_DEPTH_BUFFER_BIT);
            }
            gl.glEnable(GL20.GL_DEPTH_TEST);
            gl.glDepthFunc(GL20.GL_LEQUAL);
            gl.glBlendFuncSeparate(GL20.GL_SRC_ALPHA, GL20.GL_ZERO, GL20.GL_ONE, GL20.GL_ZERO);
            drawing.run();
            // Both cards in an opacity group share colour, depth and crop. Only
            // the last draw needs to copy the group's multisample colour for composition.
            if (multisampleTarget != 0 && resolveColour) {
                GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, multisampleTarget);
                GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, layer.getFramebufferHandle());
                int x1 = x0 + resolveWidth, y1 = y0 + resolveHeight;
                GL30C.glBlitFramebuffer(x0, y0, x1, y1, x0, y0, x1, y1,
                        GL20.GL_COLOR_BUFFER_BIT, GL20.GL_NEAREST);
            }
        } finally {
            if (restoreScissor) gl.glDisable(GL20.GL_SCISSOR_TEST);
            if (!previousMultisample) GL11C.glDisable(GL13C.GL_MULTISAMPLE);
            gl.glDisable(GL20.GL_DEPTH_TEST);
            gl.glDisable(GL20.GL_CULL_FACE);
            gl.glBlendFuncSeparate(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA,
                    GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA);
            gl.glBindFramebuffer(GL20.GL_FRAMEBUFFER, parent.get(0));
            gl.glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
        }
        if (grouping) {
            groupWidth = worldWidth;
            groupHeight = worldHeight;
            groupHasCards = true;
        } else {
            if (clipped) {
                gl.glEnable(GL20.GL_SCISSOR_TEST);
                gl.glScissor(x, y, (int) clip.width, (int) clip.height);
            }
            try {
                composite(worldWidth, worldHeight, 1f);
            } finally {
                if (clipped) gl.glDisable(GL20.GL_SCISSOR_TEST);
            }
        }
    }

    void setSupersamplingAllowed(boolean enabled) {
        if (supersamplingAllowed != enabled) {
            supersamplingAllowed = enabled;
            nativeWidth = 0; // Reallocate at the new scale on the next draw.
        }
    }

    /** Reserve the cropped target without drawing into the lobby or advancing a presentation. */
    void prepareLayer() {
        ensureLayer(Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
        composites.batch(resolve);
    }

    private void ensureLayer(int w, int h) {
        boolean cropped = regionWidth > 0;
        int neededWidth = cropped ? regionWidth : w;
        int neededHeight = cropped ? regionHeight : h;
        if (layer != null && nativeWidth == w && nativeHeight == h
                && neededWidth * resolutionScale <= layer.getWidth()
                && neededHeight * resolutionScale <= layer.getHeight()) return;

        int width = neededWidth;
        int height = neededHeight;
        int maximum = GL11C.glGetInteger(GL20.GL_MAX_TEXTURE_SIZE);
        if (cropped) {
            width = cropCapacity(neededWidth, w);
            height = cropCapacity(neededHeight, h);
            if (layer != null && nativeWidth == w && nativeHeight == h) {
                width = Math.max(width, layer.getWidth() / resolutionScale);
                height = Math.max(height, layer.getHeight() / resolutionScale);
            }
        }
        if (layer != null) {
            layer.dispose();
            layer = null;
        }
        resolutionScale = 1;
        if (supersamplingAllowed && resolve != Resolve.NATIVE && cropped && width <= maximum / 2 && height <= maximum / 2) {
            var limits = BufferUtils.newIntBuffer(2);
            GL11C.glGetIntegerv(GL20.GL_MAX_VIEWPORT_DIMS, limits);
            if (w <= limits.get(0) / 2 && h <= limits.get(1) / 2) resolutionScale = 2;
        }
        createMultisample(width * resolutionScale, height * resolutionScale);
        if (supersamplingAllowed && !cropped && requestedSamples > 0 && multisampleTarget == 0
                && w <= maximum / 2 && h <= maximum / 2) {
            resolutionScale = 2;
        }
        // 24-bit depth keeps the two thin sheets distinct even with MSAA off.
        var builder = new com.badlogic.gdx.graphics.glutils.GLFrameBuffer.FrameBufferBuilder(
                width * resolutionScale, height * resolutionScale);
        builder.addBasicColorTextureAttachment(Pixmap.Format.RGBA8888);
        if (multisampleTarget == 0) builder.addDepthRenderBuffer(GL30C.GL_DEPTH_COMPONENT24);
        layer = builder.build();
        Texture.TextureFilter filter = resolutionScale > 1 || resolve == Resolve.CARD_SILHOUETTE
                ? Texture.TextureFilter.Linear : Texture.TextureFilter.Nearest;
        layer.getColorBufferTexture().setFilter(filter, filter);
        if (multisampleSamples != reportedSamples && multisampleSamples != requestedSamples) {
            Gdx.app.log("3D rendering", "Offscreen MSAA requested " + requestedSamples
                    + "x, driver granted " + multisampleSamples + " sample(s)");
        }
        reportedSamples = multisampleSamples;
        nativeWidth = w;
        nativeHeight = h;
    }

    private static int cropCapacity(int needed, int limit) {
        return Math.min(limit, (needed + CROP_BLOCK_SIZE - 1) / CROP_BLOCK_SIZE * CROP_BLOCK_SIZE);
    }

    private void composite(float worldWidth, float worldHeight, float opacity) {
        SpriteBatch composite = composites.batch(resolve);
        composite.setProjectionMatrix(projection.setToOrtho2D(0f, 0f, worldWidth, worldHeight));
        composite.setColor(opacity, opacity, opacity, opacity);
        composite.begin();
        if (resolve == Resolve.CARD_SILHOUETTE) {
            float dx = (float) resolutionScale / layer.getWidth();
            float dy = (float) resolutionScale / layer.getHeight();
            int width = regionWidth > 0 ? regionWidth : nativeWidth;
            int height = regionWidth > 0 ? regionHeight : nativeHeight;
            composite.getShader().setUniformf("u_pixelBounds", dx, dy,
                    (width - 0.5f) * dx, (height - 0.5f) * dy);
        }
        if (regionWidth > 0) {
            // At 2x, linear sampling averages the four subpixels on the
            // original pixel grid. The resolve texture is premultiplied.
            composite.draw(layer.getColorBufferTexture(),
                    regionX * worldWidth / nativeWidth, regionY * worldHeight / nativeHeight,
                    regionWidth * worldWidth / nativeWidth, regionHeight * worldHeight / nativeHeight,
                    0f, 0f, regionWidth * resolutionScale / (float) layer.getWidth(),
                    regionHeight * resolutionScale / (float) layer.getHeight());
        } else {
            composite.draw(layer.getColorBufferTexture(), 0f, 0f, worldWidth, worldHeight,
                    0f, 0f, 1f, 1f);
        }
        composite.end();
        // The resolved layer uses premultiplied alpha. ShapeRenderer does not
        // set its own blend function, so return to the table's straight-alpha
        // contract before drawing translucent glass and button highlights.
        Gdx.gl.glBlendFuncSeparate(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA,
                GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA);
    }

    private void createMultisample(int width, int height) {
        disposeMultisample();
        if (requestedSamples < 2 || !GL.getCapabilities().OpenGL30) return;
        int samples = Math.min(requestedSamples, GL11C.glGetInteger(GL30C.GL_MAX_SAMPLES));
        if (samples < 2) return;
        multisampleTarget = GL30C.glGenFramebuffers();
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, multisampleTarget);
        multisampleColour = GL30C.glGenRenderbuffers();
        GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, multisampleColour);
        GL30C.glRenderbufferStorageMultisample(GL30C.GL_RENDERBUFFER, samples,
                GL11C.GL_RGBA8, width, height);
        GL30C.glFramebufferRenderbuffer(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0,
                GL30C.GL_RENDERBUFFER, multisampleColour);
        multisampleDepth = GL30C.glGenRenderbuffers();
        GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, multisampleDepth);
        GL30C.glRenderbufferStorageMultisample(GL30C.GL_RENDERBUFFER, samples,
                GL30C.GL_DEPTH_COMPONENT24, width, height);
        GL30C.glFramebufferRenderbuffer(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT,
                GL30C.GL_RENDERBUFFER, multisampleDepth);
        if (GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            disposeMultisample();
        } else {
            multisampleSamples = Math.max(0, GL11C.glGetInteger(GL13C.GL_SAMPLES));
        }
        GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, 0);
    }

    private void disposeMultisample() {
        if (multisampleTarget != 0) GL30C.glDeleteFramebuffers(multisampleTarget);
        if (multisampleColour != 0) GL30C.glDeleteRenderbuffers(multisampleColour);
        if (multisampleDepth != 0) GL30C.glDeleteRenderbuffers(multisampleDepth);
        multisampleTarget = multisampleColour = multisampleDepth = 0;
        multisampleSamples = 0;
    }

    private void captureSurface(FloatArray source) {
        int length = (columns + 1) * (rows + 1) * 3;
        if (grid.length < length) {
            grid = new float[length];
            normals = new float[length];
        }
        // The caller supplies one position per grid vertex, in row-major order.
        for (int cell = 0, offset = 0; cell < length; cell += 3, offset += 6) {
            System.arraycopy(source.items, offset, grid, cell, 3);
        }
        for (int row = 0; row <= rows; row++) {
            for (int column = 0; column <= columns; column++) {
                int at = (row * (columns + 1) + column) * 3;
                int left = (row * (columns + 1) + Math.max(0, column - 1)) * 3;
                int right = (row * (columns + 1) + Math.min(columns, column + 1)) * 3;
                int far = (Math.max(0, row - 1) * (columns + 1) + column) * 3;
                int near = (Math.min(rows, row + 1) * (columns + 1) + column) * 3;
                tangent.set(grid[right] - grid[left], grid[right + 1] - grid[left + 1],
                        grid[right + 2] - grid[left + 2]);
                normal.set(grid[near] - grid[far], grid[near + 1] - grid[far + 1],
                        grid[near + 2] - grid[far + 2]).crs(tangent).nor();
                normals[at] = normal.x;
                normals[at + 1] = normal.y;
                normals[at + 2] = normal.z;
            }
        }
    }

    private void rimVertex(int edge, int side) {
        int index = contour.rimSamples[edge % contour.rimSamples.length];
        appendSurfaceVertex(index, side);
        vertices.items[vertices.size - 4] = .94f;
    }

    private void appendSurfaceVertex(int index, int side) {
        vertices.addAll(surfaceSamples.items, (2 * index + side) * 9, 9);
    }

    private void sampleSurface() {
        surfaceSamples.clear();
        surfaceSamples.ensureCapacity(contour.sampleUvs.size * 9);
        for (int i = 0; i < contour.sampleUvs.size; i += 2) {
            float u = contour.sampleUvs.items[i], v = contour.sampleUvs.items[i + 1];
            interpolate(point, grid, u, v);
            interpolate(normal, normals, u, v);
            sampleSide(u, v, 1f);
            sampleSide(u, v, -1f);
        }
    }

    private void sampleSide(float u, float v, float side) {
        // Do not renormalize the offset: the face triangles interpolate the
        // vertex offsets linearly. The rim must meet that very same surface.
        surfaceSamples.add(point.x + side * halfThickness * normal.x,
                point.y - halfThickness + side * halfThickness * normal.y,
                point.z + side * halfThickness * normal.z, u);
        surfaceSamples.add(v, 1f);
        surfaceSamples.add(normal.x * side, normal.y * side, normal.z * side);
    }

    private void interpolate(Vector3 out, float[] values, float u, float v) {
        float x = u * columns;
        float y = v * rows;
        int column = Math.min(columns - 1, (int) x);
        int row = Math.min(rows - 1, (int) y);
        float fx = x - column;
        float fy = y - row;
        int a = (row * (columns + 1) + column) * 3;
        int b = a + (columns + 1) * 3;
        out.set(0f, 0f, 0f);
        // This is the actual diagonal used by the grid triangles. Bilinear
        // interpolation would place the rim off the bent face between cells.
        if (fx + fy <= 1f) {
            out.mulAdd(pointAt(tangent, values, a), 1f - fx - fy);
            out.mulAdd(pointAt(tangent, values, a + 3), fx);
            out.mulAdd(pointAt(tangent, values, b), fy);
        } else {
            out.mulAdd(pointAt(tangent, values, a + 3), 1f - fy);
            out.mulAdd(pointAt(tangent, values, b), 1f - fx);
            out.mulAdd(pointAt(tangent, values, b + 3), fx + fy - 1f);
        }
    }

    private static Vector3 pointAt(Vector3 out, float[] values, int at) {
        return out.set(values[at], values[at + 1], values[at + 2]);
    }

    private void ensureFaceMesh(GdxCardContour shape) {
        if (indexedContour == shape) return;
        if (faceMesh == null || faceMesh.getMaxVertices() < shape.sampleUvs.size
                || faceMesh.getMaxIndices() < shape.faceIndices.length) {
            if (faceMesh != null) faceMesh.dispose();
            faceMesh = new Mesh(false, shape.sampleUvs.size, shape.faceIndices.length,
                    new VertexAttribute(Usage.Position, 3, "a_position"),
                    new VertexAttribute(Usage.TextureCoordinates, 2, "a_texCoord0"),
                    new VertexAttribute(Usage.Generic, 1, "a_light"),
                    new VertexAttribute(Usage.Normal, 3, "a_normal"));
        }
        faceMesh.setIndices(shape.faceIndices);
        indexedContour = shape;
    }

    private void ensureMesh(int count) {
        if (mesh == null || capacity < count) {
            if (mesh != null) mesh.dispose();
            capacity = Math.max(count, Math.max(4096, capacity * 3 / 2));
            mesh = new Mesh(false, capacity, 0,
                    new VertexAttribute(Usage.Position, 3, "a_position"),
                    new VertexAttribute(Usage.TextureCoordinates, 2, "a_texCoord0"),
                    new VertexAttribute(Usage.Generic, 1, "a_light"),
                    new VertexAttribute(Usage.Normal, 3, "a_normal"));
        }
    }

    private void draw(ShaderProgram shader) {
        draw(shader, vertices);
    }

    private void draw(ShaderProgram shader, FloatArray geometry) {
        ensureMesh(geometry.size / 9);
        mesh.setVertices(geometry.items, 0, geometry.size);
        mesh.render(shader, GL20.GL_TRIANGLES);
    }

    static Mesh uploadSolid(Mesh mesh, FloatArray geometry) {
        int count = geometry.size / 9;
        if (mesh == null || count > mesh.getMaxVertices()) {
            int capacity = count;
            if (mesh != null) {
                capacity = Math.max(count, mesh.getMaxVertices() * 3 / 2);
                mesh.dispose();
            }
            mesh = new Mesh(Mesh.VertexDataType.VertexBufferObject, true, capacity, 0,
                    new VertexAttribute(Usage.Position, 3, "a_position"),
                    new VertexAttribute(Usage.TextureCoordinates, 2, "a_texCoord0"),
                    new VertexAttribute(Usage.Generic, 1, "a_light"),
                    new VertexAttribute(Usage.Normal, 3, "a_normal"));
        }
        mesh.setVertices(geometry.items, 0, geometry.size);
        return mesh;
    }

    @Override public void dispose() {
        disposeMultisample();
        if (layer != null) layer.dispose();
        if (mesh != null) mesh.dispose();
        if (faceMesh != null) faceMesh.dispose();
        if (ownsComposites) composites.dispose();
    }
}
