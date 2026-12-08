/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.LifecycleListener;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import java.util.Locale;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.opengl.GL30C.*;

/** Warms the driver's first indexed, blended, multisampled chip draw without blocking the table. */
final class GdxStandingChipPipelinePreparation implements LifecycleListener {
    private static final int SIZE = 64;
    private static GLCapabilities warmedContext;
    private static int warmedSamples;

    private final Application app;
    private final Thread worker;
    private long window;

    private GdxStandingChipPipelinePreparation(Application app, long window, int samples,
            String vertex, String fragment) {
        this.app = app;
        this.window = window;
        worker = new Thread(() -> prepare(window, samples, vertex, fragment), "CoronaPoker OpenGL chip preparation");
        worker.setDaemon(true);
    }

    static void begin(int requestedSamples, String vertexSource, String fragmentSource) {
        if (requestedSamples < 2 || !System.getProperty("os.name", "").startsWith("Windows")) return;
        GLCapabilities capabilities = GL.getCapabilities();
        if (!capabilities.OpenGL30) return;
        String vendor = glGetString(GL_VENDOR);
        if (vendor == null) return;
        vendor = vendor.toLowerCase(Locale.ROOT);
        if (!vendor.startsWith("ati technologies") && !vendor.startsWith("advanced micro devices")
                && !vendor.startsWith("amd")) return;
        long context = GLFW.glfwGetCurrentContext();
        int samples = Math.min(requestedSamples, glGetInteger(GL_MAX_SAMPLES));
        if (context == 0L || samples < 2 || capabilities == warmedContext && samples == warmedSamples) return;
        long hidden = createHiddenContext(context);
        if (hidden == 0L) return;

        Application app = Gdx.app;
        String vertex = prepend(ShaderProgram.prependVertexCode, vertexSource);
        String fragment = prepend(ShaderProgram.prependFragmentCode, fragmentSource);
        var preparation = new GdxStandingChipPipelinePreparation(app, hidden, samples, vertex, fragment);
        app.addLifecycleListener(preparation);
        try {
            preparation.worker.start();
            warmedContext = capabilities;
            warmedSamples = samples;
        } catch (RuntimeException error) {
            app.removeLifecycleListener(preparation);
            preparation.dispose();
            app.error("OpenGL", "Could not start standing chip preparation", error);
        }
    }

    private void prepare(long hidden, int samples, String vertex, String fragment) {
        try {
            GLFW.glfwMakeContextCurrent(hidden);
            GL.createCapabilities();
            draw(samples, vertex, fragment);
        } catch (RuntimeException error) {
            app.error("OpenGL", "Could not prepare the standing chip pipeline", error);
        } finally {
            GL.setCapabilities(null);
            GLFW.glfwMakeContextCurrent(0L);
            app.postRunnable(() -> {
                app.removeLifecycleListener(this);
                destroyWindow();
            });
        }
    }

    @Override public void pause() {}
    @Override public void resume() {}

    @Override public void dispose() {
        if (window == 0L) return;
        boolean interrupted = false;
        // GLFW teardown must occur on the main thread after the worker releases its context.
        while (worker.isAlive()) {
            try {
                worker.join();
            } catch (InterruptedException error) {
                interrupted = true;
            }
        }
        destroyWindow();
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void destroyWindow() {
        if (window == 0L) return;
        GLFW.glfwDestroyWindow(window);
        window = 0L;
    }

    private static String prepend(String prefix, String code) {
        return prefix == null ? code : prefix + code;
    }

    private static long createHiddenContext(long shared) {
        GLFW.glfwDefaultWindowHints();
        try {
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR,
                    GLFW.glfwGetWindowAttrib(shared, GLFW.GLFW_CONTEXT_VERSION_MAJOR));
            GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR,
                    GLFW.glfwGetWindowAttrib(shared, GLFW.GLFW_CONTEXT_VERSION_MINOR));
            GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE,
                    GLFW.glfwGetWindowAttrib(shared, GLFW.GLFW_OPENGL_PROFILE));
            return GLFW.glfwCreateWindow(1, 1, "CoronaPoker OpenGL preparation", 0L, shared);
        } finally {
            GLFW.glfwDefaultWindowHints();
        }
    }

    private static void draw(int samples, String vertex, String fragment) {
        int vs = compile(GL_VERTEX_SHADER, vertex);
        int fs = compile(GL_FRAGMENT_SHADER, fragment);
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

    private static int compile(int type, String source) {
        int shader = glCreateShader(type);
        glShaderSource(shader, source);
        glCompileShader(shader);
        return shader;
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
