/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledOnOs(OS.WINDOWS)
@Tag("certification")
class GdxDisplayChangeEventsWindowsTest {

    @Test
    void receivesNativeMoveLifecycleAndUnhooksOnClose() {
        assertTrue(GLFW.glfwInit());
        long window = 0;
        try {
            GLFW.glfwDefaultWindowHints();
            GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED, GLFW.GLFW_FALSE);
            window = GLFW.glfwCreateWindow(64, 64, "Display notifications test", 0, 0);
            assertNotEquals(0, window);
            assertEquals(GLFW.GLFW_FALSE, GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_VISIBLE));
            assertEquals(GLFW.GLFW_FALSE, GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED));
            HWND handle = new HWND(Pointer.createConstant(GLFWNativeWin32.glfwGetWin32Window(window)));
            List<String> notifications = new ArrayList<>();
            var events = GdxDisplayChangeEvents.WindowsEvents.attach(window,
                    () -> notifications.add("change"), dragging -> notifications.add(dragging.toString()));
            assertNotNull(events);
            try (events) {
                send(handle, 0x0231);
                send(handle, 0x0003);
                send(handle, 0x0232);
                assertEquals(List.of("true", "change", "false"), notifications);
            }
            send(handle, 0x0003);
            assertEquals(3, notifications.size());
        } finally {
            if (window != 0) GLFW.glfwDestroyWindow(window);
            GLFW.glfwTerminate();
        }
    }

    private static void send(HWND window, int message) {
        User32.INSTANCE.SendMessage(window, message, new WPARAM(0), new LPARAM(0));
    }
}
