/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.glutils.FileTextureData;
import com.badlogic.gdx.utils.Disposable;

/** Lossless repeats generated with the game's cloth preparation for the bundled felts. */
final class GdxPreparedFelt implements Disposable {
    private static final int CLOTH_SOURCE_WIDTH = 1254;
    private static final float CLOTH_SOURCE_SPAN = 512f;

    // The persistent frontend and a live (or retiring) table may use the
    // same managed texture. All acquisitions and releases run on the GL thread.
    final Texture texture;
    private int owners = 1;

    GdxPreparedFelt(Texture texture) {
        this.texture = texture;
    }

    GdxPreparedFelt retain() {
        if (owners == 0) throw new IllegalStateException("Felt already released");
        owners++;
        return this;
    }

    @Override public void dispose() {
        if (owners == 0) throw new IllegalStateException("Felt already released");
        if (--owners == 0) texture.dispose();
    }

    static GdxPreparedFelt load(String name) {
        String felt = GdxGamePresentationSettings.normalizedFelt(name);
        FileHandle source = Gdx.files.internal("images/tapete_" + felt + ".jpg");
        FileHandle repeat = Gdx.files.classpath("images/cloth-repeat/" + felt + ".cim");
        // Gdx internal assets allow filesystem replacements. Their pixels still
        // go through the original preparation for the exact replacement image.
        if (source.file().isFile() || !repeat.exists()) return new GdxPreparedFelt(GdxFeltMaterial.load(felt));

        Texture texture = new Texture(new PreparedCloth(repeat));
        texture.setFilter(GdxFeltMaterial.minificationFilter(), Texture.TextureFilter.Linear);
        texture.setAnisotropicFilter(8f);
        texture.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.Repeat);
        return new GdxPreparedFelt(texture);
    }

    float tileSpan() {
        if (texture.getTextureData() instanceof PreparedCloth) {
            return CLOTH_SOURCE_SPAN * texture.getWidth() / CLOTH_SOURCE_WIDTH;
        }
        return GdxFeltMaterial.tileSpan(texture);
    }

    private static final class PreparedCloth extends FileTextureData {
        PreparedCloth(FileHandle file) { super(file, null, Pixmap.Format.RGB888, true); }
    }
}
