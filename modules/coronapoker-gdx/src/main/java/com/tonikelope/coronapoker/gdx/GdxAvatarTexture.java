/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.Disposable;
import java.nio.file.Path;
import java.util.regex.Pattern;

/** Render-thread ownership for a portrait shared across the lobby/table handoff. */
final class GdxAvatarTexture implements Disposable {
    private static final Pattern IMMUTABLE = Pattern.compile("[0-9a-f]{24}[.]img|[0-9a-f]{64}[.]png");
    private final Texture texture;
    private int owners = 1;

    GdxAvatarTexture(String path) {
        texture = GdxTextureQuality.loadUi(Gdx.files.absolute(path));
    }

    static boolean contentNamed(String path) {
        return IMMUTABLE.matcher(Path.of(path).getFileName().toString()).matches();
    }

    GdxAvatarTexture retain() {
        if (owners == 0) throw new IllegalStateException("Disposed portrait");
        owners++;
        return this;
    }

    // Only one scene draws at a time. Restore its exact sampling policy on handoff.
    Texture forScene(boolean table) {
        var min = table ? Texture.TextureFilter.MipMapLinearLinear : GdxTextureQuality.uiMinificationFilter();
        if (texture.getMinFilter() != min) texture.setFilter(min, Texture.TextureFilter.Linear);
        return texture;
    }

    @Override public void dispose() {
        if (owners == 0) throw new IllegalStateException("Unbalanced portrait release");
        if (--owners == 0) texture.dispose();
    }
}
