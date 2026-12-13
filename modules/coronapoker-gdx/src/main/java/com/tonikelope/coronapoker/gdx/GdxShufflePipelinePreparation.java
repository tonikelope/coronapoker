/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL13C.*;
import static org.lwjgl.opengl.GL30C.*;

/** Warms the shuffle draws for the window and the dealer fade's offscreen target. */
final class GdxShufflePipelinePreparation {
    private static GLCapabilities warmedContext;
    private static int warmedSamples;
    private static int warmedMode;

    private GdxShufflePipelinePreparation() {}

    static void begin(String vertexSource, String fragmentSource, int mode) {
        var format = Gdx.graphics.getBufferFormat();
        if (format.samples < 2 || !GdxSharedGlPipelinePreparation.supported()) return;
        var context = GL.getCapabilities();
        if (context == warmedContext && format.samples == warmedSamples && mode == warmedMode) return;
        String vertex = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependVertexCode, vertexSource);
        String fragment = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependFragmentCode, fragmentSource);
        if (GdxSharedGlPipelinePreparation.begin("shuffle pipeline", format,
                () -> draw(vertex, fragment, mode, format.samples))) {
            warmedContext = context;
            warmedSamples = format.samples;
            warmedMode = mode;
        }
    }

    private static void draw(String vertex, String fragment, int mode, int samples) {
        if (glGetInteger(GL_SAMPLES) != samples) return;
        int vertexShader = 0, fragmentShader = 0, program = 0;
        int vao = 0, vertices = 0, indices = 0, back = 0, face = 0, shadow = 0;
        try (var stack = MemoryStack.stackPush()) {
            vertexShader = GdxSharedGlPipelinePreparation.compile(GL_VERTEX_SHADER, vertex);
            fragmentShader = GdxSharedGlPipelinePreparation.compile(GL_FRAGMENT_SHADER, fragment);
            program = glCreateProgram();
            glAttachShader(program, vertexShader);
            glAttachShader(program, fragmentShader);
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(glGetProgramInfoLog(program));
            }
            vao = glGenVertexArrays();
            vertices = glGenBuffers();
            indices = glGenBuffers();
            back = texture(GL_TEXTURE0, GL_RGB8, true);
            face = texture(GL_TEXTURE1, GL_RGB8, true);
            shadow = texture(GL_TEXTURE2, GL_RGBA8, false);

            glUseProgram(program);
            glUniform1i(glGetUniformLocation(program, "u_back"), 0);
            glUniform1i(glGetUniformLocation(program, "u_face"), 1);
            glUniform1i(glGetUniformLocation(program, "u_shadow"), 2);
            glUniform1f(glGetUniformLocation(program, "u_shadowTexel"), 1f / GdxRiffleShuffle.SHADOW_SIZE);
            glUniform1f(glGetUniformLocation(program, "u_feltOpacity"), 1f);
            float artwork = GdxCardSampling.shaderValue(mode);
            glUniform1f(glGetUniformLocation(program, "u_gameFilter"), artwork < 0f ? 0f : 1f);
            glUniform1f(glGetUniformLocation(program, "u_artworkSmooth"), artwork);
            glUniform1f(glGetUniformLocation(program, "u_artworkLodBias"), CoronaPokerGdxTable.cardArtworkLodBias(mode));
            glUniform1f(glGetUniformLocation(program, "u_projectedArtwork"), 1f / GdxShuffleGeometry.STANDARD_ASPECT);
            var identity = stack.floats(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f);
            glUniformMatrix4fv(glGetUniformLocation(program, "u_camera"), false, identity);
            glUniformMatrix4fv(glGetUniformLocation(program, "u_light"), false, identity);

            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, vertices);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, indices);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, stack.shorts((short) 0, (short) 1, (short) 2), GL_STATIC_DRAW);
            attribute(program, "a_position", 3, 0);
            attribute(program, "a_texCoord0", 2, 3);
            attribute(program, "a_material", 2, 5);
            glEnable(GL_MULTISAMPLE);
            glEnable(GL_DEPTH_TEST);
            glEnable(GL_BLEND);
            glEnable(GL_CULL_FACE);
            glDepthFunc(GL_LEQUAL);
            glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
            // The felt receiver reads depth without writing it. The cards then own depth.
            glDepthMask(false);
            triangle(stack, -4f);
            glDepthMask(true);
            drawDeck(stack);
            drawIntoFadeTarget(stack, Math.min(samples, glGetInteger(GL_MAX_SAMPLES)));
            glFinish();
        } finally {
            glUseProgram(0);
            glDeleteTextures(shadow);
            glDeleteTextures(face);
            glDeleteTextures(back);
            glDeleteBuffers(indices);
            glDeleteBuffers(vertices);
            glDeleteVertexArrays(vao);
            if (program != 0) glDeleteProgram(program);
            if (fragmentShader != 0) glDeleteShader(fragmentShader);
            if (vertexShader != 0) glDeleteShader(vertexShader);
        }
    }

    private static void drawIntoFadeTarget(MemoryStack stack, int samples) {
        if (samples < 2) return;
        // Match the attachments used by GdxCardShell for the native-resolution fade.
        int side = 64;
        int target = glGenFramebuffers();
        int colour = glGenRenderbuffers();
        int depth = glGenRenderbuffers();
        try {
            glBindFramebuffer(GL_FRAMEBUFFER, target);
            glBindRenderbuffer(GL_RENDERBUFFER, colour);
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_RGBA8, side, side);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, colour);
            glBindRenderbuffer(GL_RENDERBUFFER, depth);
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_DEPTH_COMPONENT24, side, side);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
                glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
                drawDeck(stack);
            }
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glBindRenderbuffer(GL_RENDERBUFFER, 0);
            glDeleteFramebuffers(target);
            glDeleteRenderbuffers(colour);
            glDeleteRenderbuffers(depth);
        }
    }

    private static void drawDeck(MemoryStack stack) {
        // The driver can specialize the depth-only and colour passes separately.
        glColorMask(false, false, false, false);
        try {
            triangle(stack, 0f);
        } finally {
            glColorMask(true, true, true, true);
        }
        triangle(stack, 0f);
    }

    private static void triangle(MemoryStack stack, float material) {
        glBufferData(GL_ARRAY_BUFFER, stack.floats(
                -.75f, -.75f, 0f, 0f, 0f, material, 1f,
                 .75f, -.75f, 0f, 1f, 0f, material, 1f,
                   0f,  .75f, 0f, .5f, 1f, material, 1f), GL_DYNAMIC_DRAW);
        glDrawElements(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L);
    }

    private static int texture(int unit, int format, boolean artwork) {
        glActiveTexture(unit);
        int texture = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexImage2D(GL_TEXTURE_2D, 0, format, 8, 8, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, artwork ? GL_LINEAR_MIPMAP_NEAREST : GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, artwork ? GL_LINEAR : GL_NEAREST);
        if (artwork) glGenerateMipmap(GL_TEXTURE_2D);
        return texture;
    }

    private static void attribute(int program, String name, int size, int offset) {
        int location = glGetAttribLocation(program, name);
        glEnableVertexAttribArray(location);
        glVertexAttribPointer(location, size, GL_FLOAT, false, 7 * Float.BYTES, (long) offset * Float.BYTES);
    }
}
