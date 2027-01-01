/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import org.lwjgl.glfw.GLFW;

/** Owns one press-and-hold pointer gesture until its matching release. */
final class GdxPointerHold {

    private int pointer = -1;
    private int button = -1;

    // GLFW synthesizes button releases when a window loses focus. The libGDX
    // window listener may still be queued when the input queue drains.
    static boolean lostWindowFocus() {
        if (!(Gdx.graphics instanceof Lwjgl3Graphics desktop)) return false;
        long window = desktop.getWindow().getWindowHandle();
        return window != 0 && GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_VISIBLE) == GLFW.GLFW_TRUE
                && GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED) == GLFW.GLFW_FALSE;
    }

    boolean capture(int pointer, int button) {
        if (active()) return false;
        this.pointer = pointer;
        this.button = button;
        return true;
    }

    boolean owns(int pointer, int button) {
        return active() && this.pointer == pointer && this.button == button;
    }

    boolean release(int pointer, int button) {
        if (!owns(pointer, button)) return false;
        clear();
        return true;
    }

    boolean active() {
        return pointer >= 0;
    }

    void clear() {
        pointer = -1;
        button = -1;
    }
}
