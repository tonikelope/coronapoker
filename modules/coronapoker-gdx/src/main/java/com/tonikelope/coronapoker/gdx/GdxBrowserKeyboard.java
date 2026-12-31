/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Input;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.function.IntSupplier;
import org.cef.browser.LibGdxCefBrowser;

/** Delivers text through libGDX's character events and editing keys through Chromium. */
final class GdxBrowserKeyboard {

    private final GdxTextKeyRepeat repeat = new GdxTextKeyRepeat();

    boolean key(LibGdxCefBrowser browser, int event, int keycode, char character, int modifiers) {
        if (event == KeyEvent.KEY_TYPED) {
            if (!Character.isISOControl(character)) {
                browser.dispatchKey(event, KeyEvent.VK_UNDEFINED, character, modifiers);
            }
            return true;
        }
        if (event == KeyEvent.KEY_RELEASED) repeat.release(keycode);
        if (event == KeyEvent.KEY_PRESSED) {
            if (GdxTextKeyRepeat.isEditingKey(keycode)) repeat.press(keycode, browser);
            else if (!modifierKey(keycode)) repeat.clear();
        }
        return dispatch(browser, event, keycode, modifiers, false);
    }

    void update(float delta, LibGdxCefBrowser browser, IntSupplier modifiers) {
        repeat.update(delta, browser,
                keycode -> dispatch(browser, KeyEvent.KEY_PRESSED, keycode, modifiers.getAsInt(), true));
    }

    void clear() {
        repeat.clear();
    }

    private static boolean modifierKey(int key) {
        return switch (key) {
            case Input.Keys.SHIFT_LEFT, Input.Keys.SHIFT_RIGHT, Input.Keys.CONTROL_LEFT,
                    Input.Keys.CONTROL_RIGHT, Input.Keys.ALT_LEFT, Input.Keys.ALT_RIGHT,
                    Input.Keys.SYM -> true;
            default -> false;
        };
    }

    private static boolean dispatch(LibGdxCefBrowser browser, int event, int keycode,
            int modifiers, boolean repeated) {
        String key = keyName(keycode, modifiers);
        if (key == null) return false;
        boolean down = event == KeyEvent.KEY_PRESSED;
        boolean ctrl = (modifiers & InputEvent.CTRL_DOWN_MASK) != 0;
        boolean meta = (modifiers & InputEvent.META_DOWN_MASK) != 0;
        boolean shift = (modifiers & InputEvent.SHIFT_DOWN_MASK) != 0;
        boolean alt = (modifiers & InputEvent.ALT_DOWN_MASK) != 0;
        if ((ctrl || meta) && !alt && "acvxzy".contains(key)) {
            var frame = browser.getFocusedFrame();
            if (down && frame != null) {
                switch (key) {
                    case "a" -> frame.selectAll();
                    case "c" -> frame.copy();
                    case "v" -> frame.paste();
                    case "x" -> frame.cut();
                    case "y" -> frame.redo();
                    case "z" -> { if (shift) frame.redo(); else frame.undo(); }
                }
            }
            return true;
        }
        // GLFW supplies characters separately. The local views handle navigation
        // and editing actions because generated AWT events lack native scan codes.
        browser.executeJavaScript("window.coronaKey?.('" + key + "'," + down + "," + repeated
                + "," + ctrl + "," + meta + "," + shift + "," + alt + ")", browser.getURL(), 0);
        return true;
    }

    static String keyName(int key, int modifiers) {
        if ((modifiers & (InputEvent.CTRL_DOWN_MASK | InputEvent.META_DOWN_MASK)) != 0
                && key >= Input.Keys.A && key <= Input.Keys.Z) {
            return Character.toString((char) ('a' + key - Input.Keys.A));
        }
        return switch (key) {
            case Input.Keys.TAB -> "Tab";
            case Input.Keys.ENTER -> "Enter";
            case Input.Keys.NUMPAD_ENTER -> "Enter";
            case Input.Keys.BACKSPACE -> "Backspace";
            case Input.Keys.FORWARD_DEL -> "Delete";
            case Input.Keys.LEFT -> "ArrowLeft";
            case Input.Keys.RIGHT -> "ArrowRight";
            case Input.Keys.UP -> "ArrowUp";
            case Input.Keys.DOWN -> "ArrowDown";
            case Input.Keys.HOME -> "Home";
            case Input.Keys.END -> "End";
            case Input.Keys.PAGE_UP -> "PageUp";
            case Input.Keys.PAGE_DOWN -> "PageDown";
            default -> null;
        };
    }
}
