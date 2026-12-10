/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL30C.*;

/** Warms the driver's first indexed, blended, multisampled chip draw without blocking the table. */
final class GdxStandingChipPipelinePreparation {
    private static final int SIZE = 64;
    private static GLCapabilities warmedContext;
    private static int warmedSamples;

    private GdxStandingChipPipelinePreparation() {}

    static void begin(int requestedSamples, String vertexSource, String fragmentSource) {
        if (requestedSamples < 2 || !GdxSharedGlPipelinePreparation.supported()) return;
        GLCapabilities capabilities = GL.getCapabilities();
        int samples = Math.min(requestedSamples, glGetInteger(GL_MAX_SAMPLES));
        if (samples < 2 || capabilities == warmedContext && samples == warmedSamples) return;
        String vertex = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependVertexCode, vertexSource);
        String fragment = GdxSharedGlPipelinePreparation.withPrefix(ShaderProgram.prependFragmentCode, fragmentSource);
        if (GdxSharedGlPipelinePreparation.begin("standing chip pipeline", null, () -> draw(samples, vertex, fragment))) {
            warmedContext = capabilities;
            warmedSamples = samples;
        }
    }

    private static void draw(int samples, String vertex, String fragment) {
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
            pointer(program, "a_position", 3, 0);
            pointer(program, "a_texCoord0", 2, 3);
            pointer(program, "a_light", 1, 5);
            pointer(program, "a_normal", 3, 6);

            glUseProgram(program);
            glUniformMatrix4fv(glGetUniformLocation(program, "u_projection"), false,
                    stack.floats(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f));
            glUniform3f(glGetUniformLocation(program, "u_eye"), 0f, 0f, 4f);
            glUniform1f(glGetUniformLocation(program, "u_opacity"), 1f);
            glUniform1i(glGetUniformLocation(program, "u_reverse"), 1);
            glUniform1i(glGetUniformLocation(program, "u_material"), GdxPerspectiveTable.STANDING_CHIP_MATERIAL);
            glViewport(0, 0, SIZE, SIZE);
            glEnable(GL_MULTISAMPLE);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glEnable(GL_BLEND);
            glBlendFuncSeparate(GL_SRC_ALPHA, GL_ZERO, GL_ONE, GL_ZERO);
            glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
            glDrawElements(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L);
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

    private static void attach(int id, int attachment, int format, int samples) {
        glBindRenderbuffer(GL_RENDERBUFFER, id);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, format, SIZE, SIZE);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, attachment, GL_RENDERBUFFER, id);
    }

    private static void pointer(int program, String name, int axes, int offset) {
        int location = glGetAttribLocation(program, name);
        if (location < 0) return;
        glEnableVertexAttribArray(location);
        glVertexAttribPointer(location, axes, GL_FLOAT, false, 36, 4L * offset);
    }
}
