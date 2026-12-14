/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.badlogic.gdx.utils.Disposable;

/** Preserve face/edge order and each texture's original mip chain across a whole rack. */
final class GdxRackBatch implements Disposable {
    private static final int CAPACITY = 16;
    private final Texture[] slots = new Texture[CAPACITY];
    private final ShaderProgram shader;
    private int size;
    private int bound;

    static GdxRackBatch create() {
        // GLSL 1.30 supplies explicit gradients and at least 16 fragment texture units.
        if (!org.lwjgl.opengl.GL.getCapabilities().OpenGL30) return null;
        StringBuilder uniforms = new StringBuilder("uniform sampler2D u_texture;\n");
        StringBuilder samples = new StringBuilder();
        for (int i = 1; i < CAPACITY; i++) {
            uniforms.append("uniform sampler2D u_tex").append(i).append(";\n");
            samples.append("if (slot == ").append(i).append(") pixel = textureGrad(u_tex")
                    .append(i).append(", v_texCoords, dx, dy); else ");
        }
        String fragment = "#version 130\n" + uniforms + """
                varying vec4 v_color;
                varying vec2 v_texCoords;
                void main() {
                    int slot = int(v_color.r * 16.0 + 0.5);
                    vec2 dx = dFdx(v_texCoords);
                    vec2 dy = dFdy(v_texCoords);
                    vec4 pixel;
                """ + samples + """
                    pixel = textureGrad(u_texture, v_texCoords, dx, dy);
                    gl_FragColor = vec4(pixel.rgb, pixel.a * v_color.a);
                }
                """;
        ShaderProgram program = null;
        try {
            program = new ShaderProgram("#version 130\n" + CoronaPokerGdxTable.CARD_VERTEX_SHADER, fragment);
            if (!program.isCompiled()) throw new IllegalStateException(program.getLog());
            return new GdxRackBatch(program);
        } catch (RuntimeException unavailable) {
            if (program != null) program.dispose();
            Gdx.app.error("CoronaPoker GDX", "Using individual chip textures", unavailable);
            return null;
        }
    }

    private GdxRackBatch(ShaderProgram program) {
        shader = program;
        shader.bind();
        for (int i = 1; i < CAPACITY; i++) shader.setUniformi("u_tex" + i, i);
    }

    private int slot(SpriteBatch batch, Texture texture) {
        for (int i = 0; i < size; i++) if (slots[i] == texture) return i;
        if (size == CAPACITY) {
            batch.flush();
            size = 0;
        }
        int index = size++;
        bound = Math.max(bound, size);
        slots[index] = texture;
        if (index != 0) {
            texture.bind(index);
            Gdx.gl.glActiveTexture(GL20.GL_TEXTURE0);
        }
        return index;
    }

    void submit(SpriteBatch batch, Texture texture, float x, float y, float w, float h,
            float sourceV, float alpha) {
        // SpriteBatch owns unit zero. The packed red channel selects a
        // texture per quad without changing UVs, draw order or transparency.
        if (bound == 0) batch.setShader(shader);
        int index = slot(batch, texture);
        batch.setColor(index / 16f, 1f, 1f, alpha);
        batch.draw(slots[0], x, y, w, h, 0f, sourceV, 1f, 0f);
    }

    void end(SpriteBatch batch) {
        if (bound == 0) return;
        batch.setShader(null);
        java.util.Arrays.fill(slots, 0, bound, null);
        bound = size = 0;
        batch.setColor(1f, 1f, 1f, batch.getColor().a);
    }

    @Override public void dispose() {
        shader.dispose();
    }
}
