/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Graphics;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.BaseTSD.DWORD_PTR;
import com.sun.jna.platform.win32.BaseTSD.ULONG_PTR;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.LRESULT;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.win32.StdCallLibrary;
import java.util.function.Consumer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.glfw.GLFWWindowPosCallback;

/** Observes display changes on the window thread without querying display modes in callbacks. */
interface GdxDisplayChangeEvents extends AutoCloseable {

    @Override
    void close();

    static GdxDisplayChangeEvents attach(Graphics graphics, Runnable changed,
            Runnable positionChanged, Consumer<Boolean> dragging) {
        if (!(graphics instanceof Lwjgl3Graphics lwjgl) || GdxDisplayModeController.isWayland()) {
            return () -> {};
        }
        long window = lwjgl.getWindow().getWindowHandle();
        if (Platform.isWindows()) {
            GdxDisplayChangeEvents nativeEvents = WindowsEvents.attach(window, changed, dragging);
            if (nativeEvents != null) return nativeEvents;
        }
        GLFWWindowPosCallback callback = GLFWWindowPosCallback.create((handle, x, y) -> positionChanged.run());
        GLFWWindowPosCallback previous = GLFW.glfwSetWindowPosCallback(window, callback);
        if (previous != null) {
            GLFW.glfwSetWindowPosCallback(window, previous);
            callback.free();
            return () -> {};
        }
        return () -> {
            GLFW.glfwSetWindowPosCallback(window, null);
            callback.free();
        };
    }

    final class WindowsEvents {
        private static final int WM_MOVE = 0x0003;
        private static final int WM_DISPLAYCHANGE = 0x007e;
        private static final int WM_ENTERSIZEMOVE = 0x0231;
        private static final int WM_EXITSIZEMOVE = 0x0232;

        public interface SubclassProc extends StdCallLibrary.StdCallCallback {
            LRESULT invoke(HWND window, int message, WPARAM wParam, LPARAM lParam,
                    ULONG_PTR subclass, DWORD_PTR data);
        }

        public interface ComCtl32 extends StdCallLibrary {
            boolean SetWindowSubclass(HWND window, SubclassProc callback, ULONG_PTR subclass, DWORD_PTR data);

            boolean RemoveWindowSubclass(HWND window, SubclassProc callback, ULONG_PTR subclass);

            LRESULT DefSubclassProc(HWND window, int message, WPARAM wParam, LPARAM lParam);
        }

        static GdxDisplayChangeEvents attach(long window, Runnable changed, Consumer<Boolean> dragging) {
            try {
                ComCtl32 api = Native.load("comctl32", ComCtl32.class);
                HWND handle = new HWND(Pointer.createConstant(GLFWNativeWin32.glfwGetWin32Window(window)));
                ULONG_PTR id = new ULONG_PTR(1);
                SubclassProc callback = (hwnd, message, wParam, lParam, subclass, data) -> {
                    switch (message) {
                        case WM_ENTERSIZEMOVE -> dragging.accept(true);
                        case WM_EXITSIZEMOVE -> dragging.accept(false);
                        case WM_MOVE, WM_DISPLAYCHANGE -> changed.run();
                        default -> { }
                    }
                    return api.DefSubclassProc(hwnd, message, wParam, lParam);
                };
                if (api.SetWindowSubclass(handle, callback, id, new DWORD_PTR(0))) {
                    return () -> api.RemoveWindowSubclass(handle, callback, id);
                }
            } catch (LinkageError unavailable) {
                // Fall back to the GLFW position callback when the native hook is unavailable.
            }
            return null;
        }
    }
}
