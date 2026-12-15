/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.Texture.TextureFilter;

/** Artwork sampling shared by flat cards, projected artwork and the shuffle viewer. */
final class GdxCardSampling {
    // The 16-tap table filter can reconstruct finer mip levels inside the same pixel.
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

            // A narrow stroke returns to the same background on both sides. A silhouette
            // or a boundary between two solid areas must keep its original contrast.
            vec4 strokeCorrection(sampler2D artwork, vec2 uv, vec2 stepUv, float bias, vec3 center) {
                vec3 left  = texture2D(artwork, uv - stepUv * 0.76, bias + 1.78).rgb;
                vec3 right = texture2D(artwork, uv + stepUv * 0.76, bias + 1.78).rgb;
                vec3 outerLeft  = texture2D(artwork, uv - stepUv * 2.44, bias + 2.40).rgb;
                vec3 outerRight = texture2D(artwork, uv + stepUv * 2.44, bias + 2.40).rgb;
                vec3 delta = (left + right) * 0.5 - center;
                float contrast = abs(dot(delta, vec3(0.299, 0.587, 0.114)));
                float background = 1.0 - smoothstep(0.018, 0.14, length(outerLeft - outerRight));
                float jump = min(length(left - outerLeft), length(right - outerRight));
                float weight = background * (1.0 - smoothstep(0.66, 1.24, jump))
                        * smoothstep(0.012, 0.095, contrast);
                return vec4(delta, 1.0) * weight;
            }

            vec4 cardSamplePair(sampler2D artwork, vec2 uv, vec2 offset, float bias) {
                return texture2D(artwork, uv - offset, bias) + texture2D(artwork, uv + offset, bias);
            }

            // Eight subpixel samples plus four neighbours on each screen axis.
            // Keep the centre on the layer's grid, even when a mesh is rendered at 2x.
            vec4 sampleTableCard(sampler2D artwork, vec2 uv, vec2 dx, vec2 dy,
                    float bias, float layerScale, bool projected) {
                vec2 footprint = max(sqrt(dx * dx + dy * dy), vec2(0.0000001));
                vec2 slope = min(abs(dx), abs(dy)) / footprint;
                if (!projected && slope.y <= 0.002) {
                    return sampleCardBox(artwork, uv, dx, dy, bias);
                }

                // Mirror the same sample pattern for the left and right sides of a fan.
                // Keep a fixed orientation across a curved mesh to avoid a seam at a bend.
                vec2 y = !projected && dx.x * dx.y < 0.0 ? -dy : dy;
                float centerBias = bias + 0.34;
                vec4 center = cardSamplePair(artwork, uv, dx * 0.0625 + y * 0.1875, centerBias);
                center += cardSamplePair(artwork, uv, dx * 0.1875 - y * 0.4375, centerBias);
                center += cardSamplePair(artwork, uv, dx * 0.3125 - y * 0.0625, centerBias);
                center += cardSamplePair(artwork, uv, dx * 0.4375 + y * 0.3125, centerBias);
                center *= 0.125;

                // Derivatives measure a layer texel. The stroke detector must always
                // span screen pixels, independent of cropped targets and supersampling.
                float screenBias = bias + log2(layerScale);
                vec2 ramp = smoothstep(0.002, 0.07, slope);
                vec2 axes = vec2(ramp.y);
                if (projected) {
                    // A projected card can have horizontal rules and oblique sides.
                    // Weight each correction by the local direction of the artwork.
                    vec2 x = dx / footprint;
                    vec2 v = dy / footprint;
                    axes = vec2(dot(x * x, ramp), dot(v * v, ramp));
                }
                vec4 correction = axes.x * strokeCorrection(artwork, uv, dx * layerScale, screenBias, center.rgb)
                                + axes.y * strokeCorrection(artwork, uv, dy * layerScale, screenBias, center.rgb);
                // Ease off on large cards and avoid spanning unrelated ink when edge-on.
                vec2 pixel = footprint * layerScale;
                float strength = smoothstep(0.00275, 0.0054, pixel.x)
                        * (1.0 - smoothstep(0.02, 0.05, max(pixel.x, pixel.y)));
                center.rgb += correction.rgb * (0.38 * strength / max(1.0, correction.a));
                return center;
            }

            // Match the short dimension of the projected footprint. Only physical
            // cards and table reveals use screen-space stroke filtering.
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
