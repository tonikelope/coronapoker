/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Graphics;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.badlogic.gdx.utils.Disposable;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.KHRParallelShaderCompile;

/** Lets the driver compile the unchanged 3D programs while the table loads. */
final class GdxTableShaderPreparation implements Disposable {
    private final int tableProgram;
    private final int flyingProgram;

    private GdxTableShaderPreparation(int tableProgram, int flyingProgram) {
        this.tableProgram = tableProgram;
        this.flyingProgram = flyingProgram;
    }

    static boolean supported() {
        if (!(Gdx.graphics instanceof Lwjgl3Graphics)) return false;
        var caps = GL.getCapabilities();
        return caps.GL_KHR_parallel_shader_compile || caps.GL_ARB_parallel_shader_compile;
    }

    static GdxTableShaderPreparation begin(String tableVertex, String flyingVertex, String fragment) {
        int fragmentId = compile(GL20C.GL_FRAGMENT_SHADER,
                prepend(ShaderProgram.prependFragmentCode, fragment));
        int tableVertexId = compile(GL20C.GL_VERTEX_SHADER,
                prepend(ShaderProgram.prependVertexCode, tableVertex));
        int flyingVertexId = compile(GL20C.GL_VERTEX_SHADER,
                prepend(ShaderProgram.prependVertexCode, flyingVertex));
        try {
            if (fragmentId == 0 || tableVertexId == 0 || flyingVertexId == 0) return null;
            var preparation = new GdxTableShaderPreparation(
                    link(tableVertexId, fragmentId), link(flyingVertexId, fragmentId));
            if (preparation.tableProgram != 0 && preparation.flyingProgram != 0) return preparation;
            preparation.dispose();
            return null;
        } finally {
            GL20C.glDeleteShader(fragmentId);
            GL20C.glDeleteShader(tableVertexId);
            GL20C.glDeleteShader(flyingVertexId);
        }
    }

    private static String prepend(String prefix, String source) {
        return prefix == null ? source : prefix + source;
    }

    private static int compile(int type, String source) {
        int shader = GL20C.glCreateShader(type);
        if (shader != 0) {
            GL20C.glShaderSource(shader, source);
            GL20C.glCompileShader(shader);
        }
        return shader;
    }

    private static int link(int vertex, int fragment) {
        int program = GL20C.glCreateProgram();
        if (program != 0) {
            GL20C.glAttachShader(program, vertex);
            GL20C.glAttachShader(program, fragment);
            GL20C.glLinkProgram(program);
        }
        return program;
    }

    boolean ready() {
        return complete(tableProgram) && complete(flyingProgram);
    }

    private static boolean complete(int program) {
        // ARB and KHR use the same non-blocking completion query.
        return GL20C.glGetProgrami(program, KHRParallelShaderCompile.GL_COMPLETION_STATUS_KHR) != 0;
    }

    @Override public void dispose() {
        GL20C.glDeleteProgram(tableProgram);
        GL20C.glDeleteProgram(flyingProgram);
    }
}
