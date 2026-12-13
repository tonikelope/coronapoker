/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.utils.ScreenUtils;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;
import static org.junit.jupiter.api.Assertions.*;

@Tag("certification")
class GdxShuffleDepthGpuTest {
    @Test
    void fullDeckPreservesEveryColourSampleAndRestoresWrites() {
        var config = new Lwjgl3ApplicationConfiguration();
        config.setInitialVisible(false);
        config.disableAudio(true);
        config.setWindowedMode(800, 450);
        config.setBackBufferConfig(8, 8, 8, 8, 24, 0, 4);
        new Lwjgl3Application(new ApplicationAdapter() {
            @Override public void create() {
                long handle = ((Lwjgl3Graphics) Gdx.graphics).getWindow().getWindowHandle();
                assertEquals(0, GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_VISIBLE));
                assertEquals(0, GLFW.glfwGetWindowAttrib(handle, GLFW.GLFW_FOCUSED));
                var table = new GdxPerspectiveTable(Gdx.graphics.getBufferFormat().samples);
                var deck = new GdxRiffleShuffle();
                var back = new Texture(Gdx.files.internal("images/decks/goliat/hq/trasera.jpg"), true);
                var face = new Texture(Gdx.files.internal("images/decks/goliat/hq/A_C.jpg"), true);
                try {
                    Texture[] faces = new Texture[GdxShuffleGeometry.CARDS];
                    Arrays.fill(faces, face);
                    table.layout(800, 450, 234);
                    var matrix = new Matrix4();
                    float aspect = GdxShuffleGeometry.STANDARD_ASPECT;
                    table.shuffleProjection(matrix, 234, 173, aspect, 37);
                    byte[] previous = null;
                    for (var motion : GdxShuffleGeometry.Motion.values()) {
                        for (float progress : new float[]{0f, .32f, .66f, .91f, 1f}) {
                            deck.prepare(progress * motion.duration(), GdxRiffleShuffle.View.PERSPECTIVE,
                                    motion, aspect);
                            byte[] reference = draw(deck, matrix, back, faces, false);
                            byte[] actual = draw(deck, matrix, back, faces, true);
                            assertArrayEquals(reference, actual, motion + " at " + progress);
                            if (previous != null && progress == .66f) assertFalse(Arrays.equals(previous, actual));
                            previous = actual;
                        }
                    }
                } finally {
                    face.dispose();
                    back.dispose();
                    deck.dispose();
                    table.dispose();
                    Gdx.app.exit();
                }
            }
        }, config);
    }

    private static byte[] draw(GdxRiffleShuffle deck, Matrix4 matrix, Texture back, Texture[] faces,
            boolean useDepthPass) {
        GL20 gl = Gdx.gl;
        gl.glDepthMask(true);
        ScreenUtils.clear(.19f, .29f, .23f, 1f, true);
        boolean[] writes = {true};
        int[] passes = {0};
        // Disable depth writes during the masked draw to reproduce the original single pass.
        Gdx.gl = (GL20) Proxy.newProxyInstance(GL20.class.getClassLoader(), new Class<?>[]{GL20.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("glColorMask")) {
                        writes[0] = (boolean) args[0];
                        for (Object channel : args) assertEquals(writes[0], channel);
                        if (!writes[0]) passes[0]++;
                        if (!useDepthPass) gl.glDepthMask(writes[0]);
                    }
                    return method.invoke(gl, args);
                });
        try {
            deck.drawOnTable(matrix, back, faces, GdxCardSmaaRenderer.RENDERING_SMOOTH_AF);
            assertEquals(1, passes[0]);
            assertTrue(writes[0]);
            assertEquals(GL20.GL_NO_ERROR, gl.glGetError());
            return ScreenUtils.getFrameBufferPixels(0, 0, Gdx.graphics.getBackBufferWidth(),
                    Gdx.graphics.getBackBufferHeight(), false);
        } finally {
            Gdx.gl = gl;
            gl.glColorMask(true, true, true, true);
            gl.glDepthMask(true);
        }
    }
}
