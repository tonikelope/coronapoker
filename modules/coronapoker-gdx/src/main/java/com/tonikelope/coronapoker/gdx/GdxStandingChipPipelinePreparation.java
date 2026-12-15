/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL30C.*;

/** Warms chip, shadow and card passes for both initial table views. */
final class GdxStandingChipPipelinePreparation {
    private static final int SIZE = 64;
    private static GLCapabilities warmedContext;
    private static int warmedSamples;

    private GdxStandingChipPipelinePreparation() {}

    static void begin(int requestedSamples, String vertexSource, String fragmentSource) {
        if (!GdxSharedGlPipelinePreparation.supported()) return;
        GLCapabilities capabilities = GL.getCapabilities();
        // The window still needs the projected print and card composite with MSAA off.
        int granted = Math.min(requestedSamples, glGetInteger(GL_MAX_SAMPLES));
        int samples = granted < 2 ? 0 : granted;
        if (capabilities == warmedContext && samples == warmedSamples) return;
        String vertex = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependVertexCode, vertexSource);
        String fragment = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependFragmentCode, fragmentSource);
        String flying = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependVertexCode,
                GdxFlyingChipBatch.VERTEX);
        String cardVertex = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependVertexCode,
                CoronaPokerGdxTable.CARD_VERTEX_SHADER);
        String cardFragment = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependFragmentCode,
                GdxCardShell.CARD_COMPOSITE_FRAGMENT);
        var format = Gdx.graphics.getBufferFormat();
        if (GdxSharedGlPipelinePreparation.begin("3D table pipeline", format,
                () -> draw(samples, vertex, fragment, cardVertex, cardFragment, flying))) {
            warmedContext = capabilities;
            warmedSamples = samples;
        }
    }

    private static void draw(int samples, String vertex, String fragment,
            String cardVertex, String cardFragment, String flying) {
        int vs = GdxSharedGlPipelinePreparation.compile(GL_VERTEX_SHADER, vertex);
        int fs = GdxSharedGlPipelinePreparation.compile(GL_FRAGMENT_SHADER, fragment);
        int program = glCreateProgram();
        int framebuffer = glGenFramebuffers();
        int color = glGenRenderbuffers(), depth = glGenRenderbuffers();
        int vertexArray = glGenVertexArrays();
        int buffer = glGenBuffers(), indices = glGenBuffers();
        int texture = glGenTextures();
        try (var stack = MemoryStack.stackPush()) {
            glAttachShader(program, vs);
            glAttachShader(program, fs);
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(glGetProgramInfoLog(program));
            }
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            attach(color, GL_COLOR_ATTACHMENT0, GL_RGBA8, samples);
            attach(depth, GL_DEPTH_ATTACHMENT, GL_DEPTH_COMPONENT24, samples);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return;

            glBindTexture(GL_TEXTURE_2D, texture);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, SIZE, SIZE, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glGenerateMipmap(GL_TEXTURE_2D);
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, texture);
            glActiveTexture(GL_TEXTURE0);

            glBindVertexArray(vertexArray);
            glBindBuffer(GL_ARRAY_BUFFER, buffer);
            glBufferData(GL_ARRAY_BUFFER, stack.floats(
                    -.5f, -.5f, 0f, .25f, .25f, 1f, 0f, 0f, 1f,
                     .5f, -.5f, 0f, .75f, .25f, 1f, 0f, 0f, 1f,
                     0f, .5f, 0f, .5f, .75f, 1f, 0f, 0f, 1f), GL_DYNAMIC_DRAW);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, indices);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, stack.shorts((short) 0, (short) 1, (short) 2), GL_STATIC_DRAW);
            glViewport(0, 0, SIZE, SIZE);
            glEnable(GL_MULTISAMPLE);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glEnable(GL_BLEND);
            glBlendFuncSeparate(GL_SRC_ALPHA, GL_ZERO, GL_ONE, GL_ZERO);
            drawChip(stack, program, false);
            prepareFlyingChip(stack, flying, fs);
            glUseProgram(program);
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            prepareDealShadow(stack, program);
            prepareCardComposite(stack, cardVertex, cardFragment);
            glFinish();
        } finally {
            glUseProgram(0);
            glDeleteProgram(program);
            glDeleteShader(vs);
            glDeleteShader(fs);
            glDeleteFramebuffers(framebuffer);
            glDeleteRenderbuffers(color);
            glDeleteRenderbuffers(depth);
            glDeleteVertexArrays(vertexArray);
            glDeleteBuffers(buffer);
            glDeleteBuffers(indices);
            glDeleteTextures(texture);
        }
    }

    private static void drawChip(MemoryStack stack, int program, boolean flying) {
        pointer(program, "a_position", 3, 0);
        pointer(program, "a_texCoord0", 2, 3);
        pointer(program, flying ? "a_slot" : "a_light", 1, 5);
        pointer(program, "a_normal", 3, 6);

        glUseProgram(program);
        glUniformMatrix4fv(glGetUniformLocation(program, "u_projection"), false,
                stack.floats(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f));
        glUniform3f(glGetUniformLocation(program, "u_eye"), 0f, 0f, 4f);
        glUniform1f(glGetUniformLocation(program, "u_opacity"), 1f);
        glUniform1i(glGetUniformLocation(program, "u_material"), GdxPerspectiveTable.STANDING_CHIP_MATERIAL);
        if (flying) {
            // The test triangle's light attribute doubles as slot 1 in the batched flight shader.
            glUniform4f(glGetUniformLocation(program, "u_centers[1]"), 0f, 0f, 0f, 1f);
            glUniform4f(glGetUniformLocation(program, "u_rotations[1]"), 0f, 0f, 0f, 1f);
            glUniform4f(glGetUniformLocation(program, "u_surfaces[1]"), 1f, 0f, .4f, 0f);
        } else {
            glUniform1i(glGetUniformLocation(program, "u_reverse"), 1);
        }
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glDrawElements(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L);
    }

    private static void prepareFlyingChip(MemoryStack stack, String source, int fs) {
        int vs = GdxSharedGlPipelinePreparation.compile(GL_VERTEX_SHADER, source);
        int program = glCreateProgram();
        try {
            glAttachShader(program, vs);
            glAttachShader(program, fs);
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(glGetProgramInfoLog(program));
            }
            drawChip(stack, program, true);
        } finally {
            glUseProgram(0);
            glDeleteProgram(program);
            glDeleteShader(vs);
        }
    }

    private static void prepareDealShadow(MemoryStack stack, int program) {
        // The flight shadow is painted directly over the table with straight alpha.
        glDisable(GL_DEPTH_TEST);
        glDepthMask(false);
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
        glUniform1i(glGetUniformLocation(program, "u_material"), GdxPerspectiveTable.CARD_CONTACT_MATERIAL);
        glUniform1f(glGetUniformLocation(program, "u_aspect"), GdxShuffleGeometry.STANDARD_ASPECT);
        glUniform1f(glGetUniformLocation(program, "u_opacity"), .056f);
        glBufferData(GL_ARRAY_BUFFER, stack.floats(
                -.5f, -.5f, 0f, .25f, .25f, 1f,
                 .5f, -.5f, 0f, .75f, .25f, 1f,
                  0f,  .5f, 0f,  .5f, .75f, 1f), GL_DYNAMIC_DRAW);
        attribute(program, "a_position", 3, GL_FLOAT, false, 24, 0);
        attribute(program, "a_texCoord0", 2, GL_FLOAT, false, 24, 12);
        attribute(program, "a_light", 1, GL_FLOAT, false, 24, 20);
        glDisableVertexAttribArray(glGetAttribLocation(program, "a_normal"));
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    private static void prepareCardComposite(MemoryStack stack, String vertex, String fragment) {
        int vs = 0, fs = 0, program = 0;
        try {
            vs = GdxSharedGlPipelinePreparation.compile(GL_VERTEX_SHADER, vertex);
            fs = GdxSharedGlPipelinePreparation.compile(GL_FRAGMENT_SHADER, fragment);
            program = glCreateProgram();
            glAttachShader(program, vs);
            glAttachShader(program, fs);
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(glGetProgramInfoLog(program));
            }
            // Match SpriteBatch's position, packed color and UV layout, and its indexed draw.
            int white = 0xfeffffff;
            var vertices = stack.malloc(3 * 20);
            vertices.putFloat(-.5f).putFloat(-.5f).putInt(white).putFloat(.25f).putFloat(.25f);
            vertices.putFloat(.5f).putFloat(-.5f).putInt(white).putFloat(.75f).putFloat(.25f);
            vertices.putFloat(0f).putFloat(.5f).putInt(white).putFloat(.5f).putFloat(.75f);
            glBufferData(GL_ARRAY_BUFFER, vertices.flip(), GL_DYNAMIC_DRAW);
            attribute(program, "a_position", 2, GL_FLOAT, false, 20, 0);
            attribute(program, "a_color", 4, GL_UNSIGNED_BYTE, true, 20, 8);
            attribute(program, "a_texCoord0", 2, GL_FLOAT, false, 20, 12);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glUseProgram(program);
            glUniformMatrix4fv(glGetUniformLocation(program, "u_projTrans"), false,
                    stack.floats(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f));
            glUniform4f(glGetUniformLocation(program, "u_pixelBounds"), 1f / SIZE, 1f / SIZE, .99f, .99f);
            glBlendFuncSeparate(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            glDrawElements(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L);
        } finally {
            glUseProgram(0);
            if (program != 0) glDeleteProgram(program);
            if (fs != 0) glDeleteShader(fs);
            if (vs != 0) glDeleteShader(vs);
        }
    }

    private static void attach(int id, int attachment, int format, int samples) {
        glBindRenderbuffer(GL_RENDERBUFFER, id);
        if (samples == 0) glRenderbufferStorage(GL_RENDERBUFFER, format, SIZE, SIZE);
        else glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, format, SIZE, SIZE);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, attachment, GL_RENDERBUFFER, id);
    }

    private static void pointer(int program, String name, int axes, int offset) {
        attribute(program, name, axes, GL_FLOAT, false, 36, 4L * offset);
    }

    private static void attribute(int program, String name, int axes, int format, boolean normalized,
            int stride, long offset) {
        int location = glGetAttribLocation(program, name);
        if (location < 0) return;
        glEnableVertexAttribArray(location);
        glVertexAttribPointer(location, axes, format, normalized, stride, offset);
    }
}
