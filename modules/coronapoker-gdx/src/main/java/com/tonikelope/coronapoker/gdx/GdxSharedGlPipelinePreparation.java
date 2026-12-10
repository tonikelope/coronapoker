/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Graphics.BufferFormat;
import com.badlogic.gdx.LifecycleListener;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import java.util.Locale;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/** Runs a driver warmup in a shared, hidden context while the table loads. */
final class GdxSharedGlPipelinePreparation implements LifecycleListener {
    private final Thread worker;
    private long window;

    private GdxSharedGlPipelinePreparation(Application app, long window, String pipeline, Runnable draw) {
        this.window = window;
        worker = new Thread(() -> run(app, window, pipeline, draw), "CoronaPoker OpenGL " + pipeline);
        worker.setDaemon(true);
    }

    static boolean supported() {
        if (!(Gdx.graphics instanceof Lwjgl3Graphics) || !System.getProperty("os.name", "").startsWith("Windows")
                || !GL.getCapabilities().OpenGL30) return false;
        String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
        if (vendor == null) return false;
        vendor = vendor.toLowerCase(Locale.ROOT);
        return vendor.startsWith("ati technologies") || vendor.startsWith("advanced micro devices")
                || vendor.startsWith("amd");
    }

    static boolean begin(String pipeline, BufferFormat format, Runnable draw) {
        long context = GLFW.glfwGetCurrentContext();
        if (context == 0L) return false;
        long hidden = createHiddenContext(context, format);
        if (hidden == 0L) return false;
        Application app = Gdx.app;
        var preparation = new GdxSharedGlPipelinePreparation(app, hidden, pipeline, draw);
        app.addLifecycleListener(preparation);
        try {
            preparation.worker.start();
            return true;
        } catch (RuntimeException error) {
            app.removeLifecycleListener(preparation);
            preparation.dispose();
            app.error("OpenGL", "Could not start " + pipeline + " preparation", error);
            return false;
        }
    }

    private void run(Application app, long hidden, String pipeline, Runnable draw) {
        try {
            GLFW.glfwMakeContextCurrent(hidden);
            GL.createCapabilities();
            draw.run();
        } catch (RuntimeException error) {
            app.error("OpenGL", "Could not prepare " + pipeline, error);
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

    static String withPrefix(String prefix, String code) {
        return prefix == null ? code : prefix + code;
    }

    static int compile(int type, String source) {
        int shader = GL30C.glCreateShader(type);
        GL30C.glShaderSource(shader, source);
        GL30C.glCompileShader(shader);
        return shader;
    }

    private static long createHiddenContext(long shared, BufferFormat format) {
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
            if (format != null) {
                // The window framebuffer has a different pipeline from a multisample FBO.
                GLFW.glfwWindowHint(GLFW.GLFW_RED_BITS, format.r);
                GLFW.glfwWindowHint(GLFW.GLFW_GREEN_BITS, format.g);
                GLFW.glfwWindowHint(GLFW.GLFW_BLUE_BITS, format.b);
                GLFW.glfwWindowHint(GLFW.GLFW_ALPHA_BITS, format.a);
                GLFW.glfwWindowHint(GLFW.GLFW_DEPTH_BITS, format.depth);
                GLFW.glfwWindowHint(GLFW.GLFW_STENCIL_BITS, format.stencil);
                GLFW.glfwWindowHint(GLFW.GLFW_SAMPLES, format.samples);
            }
            int size = format == null ? 1 : 64;
            return GLFW.glfwCreateWindow(size, size, "CoronaPoker OpenGL preparation", 0L, shared);
        } finally {
            GLFW.glfwDefaultWindowHints();
        }
    }
}
