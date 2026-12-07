/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.glutils.FileTextureData;

/** Lossless repeats generated with the game's cloth preparation for the bundled felts. */
final class GdxPreparedFelt {
    private static final int CLOTH_SOURCE_WIDTH = 1254;
    private static final float CLOTH_SOURCE_SPAN = 512f;

    private GdxPreparedFelt() { }

    static Texture load(String name) {
        String felt = GdxGamePresentationSettings.normalizedFelt(name);
        FileHandle source = Gdx.files.internal("images/tapete_" + felt + ".jpg");
        FileHandle repeat = Gdx.files.classpath("images/cloth-repeat/" + felt + ".cim");
        // Gdx internal assets allow filesystem replacements. Their pixels still
        // go through the original preparation for the exact replacement image.
        if (source.file().isFile() || !repeat.exists()) return GdxFeltMaterial.load(felt);

        Texture texture = new Texture(new PreparedCloth(repeat));
        texture.setFilter(GdxFeltMaterial.minificationFilter(), Texture.TextureFilter.Linear);
        texture.setAnisotropicFilter(8f);
        texture.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.Repeat);
        return texture;
    }

    static float tileSpan(Texture texture) {
        if (texture.getTextureData() instanceof PreparedCloth) {
            return CLOTH_SOURCE_SPAN * texture.getWidth() / CLOTH_SOURCE_WIDTH;
        }
        return GdxFeltMaterial.tileSpan(texture);
    }

    private static final class PreparedCloth extends FileTextureData {
        PreparedCloth(FileHandle file) { super(file, null, Pixmap.Format.RGB888, true); }
    }
}
