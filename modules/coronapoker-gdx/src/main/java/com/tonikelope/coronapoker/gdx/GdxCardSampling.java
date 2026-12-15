/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.Texture.TextureFilter;

/** Artwork sampling shared by flat cards, projected artwork and the shuffle viewer. */
final class GdxCardSampling {
    // The 16-tap table filter can reconstruct finer mip levels at table scale.
    static final float TABLE_ARTWORK_LOD_OFFSET = -1.75f;

    static final String ARTWORK_GLSL = """
            // The box filter preserves the original straight artwork and all non-table uses.
            vec4 sampleCardBox(sampler2D artwork, vec2 uv, vec2 uvDx, vec2 uvDy, float lodBias) {
                vec4 resolved = vec4(0.0);
                resolved += texture2D(artwork, uv - uvDx * 0.03125 - uvDy * 0.34375, lodBias);
                resolved += texture2D(artwork, uv + uvDx * 0.03125 + uvDy * 0.34375, lodBias);
                resolved += texture2D(artwork, uv - uvDx * 0.09375 + uvDy * 0.15625, lodBias);
                resolved += texture2D(artwork, uv + uvDx * 0.09375 - uvDy * 0.15625, lodBias);
                resolved += texture2D(artwork, uv - uvDx * 0.15625 - uvDy * 0.46875, lodBias);
                resolved += texture2D(artwork, uv + uvDx * 0.15625 + uvDy * 0.46875, lodBias);
                resolved += texture2D(artwork, uv - uvDx * 0.21875 + uvDy * 0.03125, lodBias);
                resolved += texture2D(artwork, uv + uvDx * 0.21875 - uvDy * 0.03125, lodBias);
                resolved += texture2D(artwork, uv - uvDx * 0.28125 - uvDy * 0.28125, lodBias);
                resolved += texture2D(artwork, uv + uvDx * 0.28125 + uvDy * 0.28125, lodBias);
                resolved += texture2D(artwork, uv - uvDx * 0.34375 + uvDy * 0.40625, lodBias);
                resolved += texture2D(artwork, uv + uvDx * 0.34375 - uvDy * 0.40625, lodBias);
                resolved += texture2D(artwork, uv - uvDx * 0.40625 - uvDy * 0.09375, lodBias);
                resolved += texture2D(artwork, uv + uvDx * 0.40625 + uvDy * 0.09375, lodBias);
                resolved += texture2D(artwork, uv - uvDx * 0.46875 + uvDy * 0.21875, lodBias);
                resolved += texture2D(artwork, uv + uvDx * 0.46875 - uvDy * 0.21875, lodBias);
                return resolved * 0.0625;
            }

            vec4 cardSamplePair(sampler2D artwork, vec2 uv, vec2 offset, float bias) {
                return texture2D(artwork, uv - offset, bias) + texture2D(artwork, uv + offset, bias);
            }

            // Keep the sample pattern aligned to the printed artwork. Each axis uses
            // offsets 1, 1, 3, 3, 5, 7, 9, 11 (sixteenths of a pixel) on either side.
            // The denser centre and overlapping tails keep thin lines continuous
            // as they cross pixel boundaries. Opposite pairs preserve the centroid.
            vec4 sampleTableCard(sampler2D artwork, vec2 uv, vec2 dx, vec2 dy,
                    float bias, float layerScale, bool projected) {
                vec2 footprint = max(sqrt(dx * dx + dy * dy), vec2(0.0000001));
                if (!projected && min(abs(dx.y), abs(dy.y)) / footprint.y <= 0.002) {
                    return sampleCardBox(artwork, uv, dx, dy, bias);
                }

                mat2 basis = mat2(footprint.x, 0.0, 0.0, footprint.y);
                if (projected) {
                    // Align one screen axis with the U gradient without losing the
                    // shear of a bent card. The determinant gives the other extent.
                    float shear = (dx.x * dx.y + dy.x * dy.y) / footprint.x;
                    float height = abs(dx.x * dy.y - dy.x * dx.y) / footprint.x;
                    // At 2x, the layer resolve already averages samples at +/-0.25
                    // screen pixels. A 1.5x kernel in layer pixels matches the
                    // spread of the native filter after that average.
                    basis = mat2(footprint.x, shear, 0.0, height) * (layerScale > 1.0 ? 1.5 : 1.0);
                }
                vec4 color = cardSamplePair(artwork, uv, basis * vec2(-0.0625, -0.4375), bias);
                color += cardSamplePair(artwork, uv, basis * vec2(-0.0625,  0.1875), bias);
                color += cardSamplePair(artwork, uv, basis * vec2(-0.1875, -0.6875), bias);
                color += cardSamplePair(artwork, uv, basis * vec2(-0.1875,  0.0625), bias);
                color += cardSamplePair(artwork, uv, basis * vec2(-0.3125, -0.3125), bias);
                color += cardSamplePair(artwork, uv, basis * vec2(-0.4375,  0.5625), bias);
                color += cardSamplePair(artwork, uv, basis * vec2(-0.5625, -0.0625), bias);
                color += cardSamplePair(artwork, uv, basis * vec2(-0.6875,  0.1875), bias);
                return color * 0.0625;
            }

            // Match the short dimension of the projected footprint. Only physical
            // cards and table reveals use the paired artwork filter.
            uniform float u_tableArtworkLodOffset;
            vec4 sampleProjectedCard(sampler2D image, vec2 uv, float aspect, float smoothArtwork,
                    float layerScale) {
                if (smoothArtwork < -0.5) return texture2D(image, uv);
                vec2 dx = dFdx(uv);
                vec2 dy = dFdy(uv);
                vec2 scale = vec2(1.0, aspect);
                vec2 tx = dx * scale;
                vec2 ty = dy * scale;
                float xx = dot(tx, tx);
                float yy = dot(ty, ty);
                float area = abs(tx.x * ty.y - tx.y * ty.x);
                float stretch = clamp(max(xx, yy) / max(area, 0.00000001), 1.0, 4.0);
                float bias = (smoothArtwork > 0.5 ? -0.25 : -0.42) - log2(stretch);
                if (smoothArtwork > 0.5) {
                    bias += u_tableArtworkLodOffset;
                    if (layerScale > 0.0) return sampleTableCard(image, uv, dx, dy, bias, layerScale, true);
                    return sampleCardBox(image, uv, dx, dy, bias);
                }
                vec2 along = (xx > yy ? dx : dy) * (1.0 - 1.0 / stretch);
                vec4 ink = texture2D(image, uv, bias) * 0.32;
                ink += (texture2D(image, uv - along * 0.24, bias)
                        + texture2D(image, uv + along * 0.24, bias)) * 0.24;
                ink += (texture2D(image, uv - along * 0.48, bias)
                        + texture2D(image, uv + along * 0.48, bias)) * 0.10;
                return ink;
            }
            vec4 sampleProjectedCard(sampler2D image, vec2 uv, float aspect, float smoothArtwork) {
                return sampleProjectedCard(image, uv, aspect, smoothArtwork, 0.0);
            }
            """;

    private GdxCardSampling() {}

    static boolean smoothArtwork(int mode) {
        return mode == GdxCardSmaaRenderer.RENDERING_SMOOTH || mode == GdxCardSmaaRenderer.RENDERING_SMOOTH_AF;
    }

    static float shaderValue(int mode) {
        if (smoothArtwork(mode)) return 1f;
        return mode == GdxCardSmaaRenderer.RENDERING_BALANCED
                || mode == GdxCardSmaaRenderer.RENDERING_PERFORMANCE ? -1f : 0f;
    }

    static void bind(Texture texture, int unit, int mode) {
        boolean trilinear = mode == GdxCardSmaaRenderer.RENDERING_BALANCED
                || mode == GdxCardSmaaRenderer.RENDERING_SMOOTH_AF;
        texture.bind(unit);
        texture.unsafeSetFilter(trilinear ? TextureFilter.MipMapLinearLinear : TextureFilter.MipMapLinearNearest,
                TextureFilter.Linear);
        texture.unsafeSetAnisotropicFilter(trilinear ? 16f : 1f);
    }
}
