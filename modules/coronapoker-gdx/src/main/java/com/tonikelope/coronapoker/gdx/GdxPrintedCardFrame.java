/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.Files.FileType;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.glutils.FileTextureData;
import java.io.File;
import java.util.HashSet;
import java.util.Set;

/** Coverage of the four fine printed rules on bundled Goliat faces. */
final class GdxPrintedCardFrame {
    private static final Set<File> FACES = bundledFaces();

    private GdxPrintedCardFrame() {}

    private static Set<File> bundledFaces() {
        Set<File> files = new HashSet<>();
        for (String deck : new String[]{"goliat", "goliat4", "interstate60-goliat"}) {
            File directory = new File("images/decks/" + deck + "/hq");
            for (int id = 0; id < GdxShuffleGeometry.CARDS; id++) {
                files.add(new File(directory, GdxShuffleArtwork.code(id) + ".jpg"));
            }
        }
        return Set.copyOf(files);
    }

    static boolean supports(Texture texture) {
        return texture.getTextureData() instanceof FileTextureData data
                && supports(data.getFileHandle(), texture.getWidth(), texture.getHeight());
    }

    static boolean supports(FileHandle file, int width, int height) {
        return width == 923 && height == 1242 && file != null
                && file.type() == FileType.Internal && FACES.contains(file.file());
    }

    static final String GLSL = """
            // Zero for an unrelated face. Otherwise the number of layer texels per screen pixel.
            uniform float u_printedFrameScale;

            // Integral of a step across one layer pixel and a second, narrower
            // screen-space box. Subtract the two edges to conserve stroke area.
            float printedEdge(float x, float pixel, float filterWidth) {
                float gap = max(0.0, 0.5 * (pixel + filterWidth) - abs(x));
                float ramp = min(gap, min(pixel, filterWidth));
                float tail = ramp * (gap - 0.5 * ramp) / (pixel * filterWidth);
                return x < 0.0 ? tail : 1.0 - tail;
            }

            vec3 resolvePrintedFrame(vec2 uv, vec3 original) {
                if (u_printedFrameScale == 0.0) return original;
                // The four beveled rules have different ink densities. Their
                // centre lines are 247.7 and 260.5 texels from the paper edges.
                vec2 p = (uv - 0.5) * vec2(923.0, 1242.0);
                vec2 dx = dFdx(p), dy = dFdy(p);
                vec2 texels = max(sqrt(dx * dx + dy * dy), vec2(0.001));
                vec2 delta = (abs(p) - vec2(213.8, 360.5)) / texels;
                bool vertical = delta.x > delta.y;
                float pixel = 1.0 / u_printedFrameScale;
                float width = (vertical ? 5.51 / texels.x : 5.38 / texels.y) * pixel;
                float signedDistance = max(delta.x, delta.y) * pixel;
                float d = abs(signedDistance);
                const float filterWidth = 0.84;
                if (d >= 0.5 * (width + pixel + filterWidth) || width < 0.4) return original;

                // Fade the correction out for straight lines and grazing angles.
                vec2 slope = min(abs(dx), abs(dy)) / texels;
                float strength = smoothstep(0.004, 0.060, vertical ? slope.x : slope.y)
                        * smoothstep(0.4, 0.85, width);
                // The diagonal joins are part of the original bevel.
                strength *= smoothstep(0.10, 0.75, abs(delta.x - delta.y) * pixel);
                vec3 ink = (vertical ? (p.x < 0.0 ? vec3(47.0,44.0,137.0) : vec3(21.0,17.0,112.0))
                                     : (p.y < 0.0 ? vec3(58.0,54.0,148.0) : vec3(10.0,6.0,100.0))) / 255.0;
                float target = printedEdge(0.5 * width - d, pixel, filterWidth)
                             - printedEdge(-0.5 * width - d, pixel, filterWidth);
                // Only adjust the contribution of blue ink on light paper.
                // Keep neighbouring pips, face artwork and the ace's paper tint.
                float coverage = (1.0 - original.g) / (1.0 - ink.g);
                float blue = original.b - original.g;
                strength *= 1.0 - smoothstep(0.025, 0.065, abs(original.r - original.g));
                strength *= 1.0 - smoothstep(0.065, 0.18, abs(blue - coverage * (ink.b - ink.g)));
                // A foreshortened inner edge can share a pixel with a pip.
                // Require visible ink there before correcting the subpixel.
                if (signedDistance < 0.0) {
                    strength *= max(smoothstep(0.005, 0.05, blue), smoothstep(0.75, 1.10, width));
                }
                // Keep the original blue contrast even at the light end of
                // the ramp, where raising all channels would clip blue first.
                float headroom = (1.0 - original.b) / (1.0 - ink.g);
                float change = clamp(target - coverage, -min(headroom, 0.115), 0.115);
                vec3 resolved = original + (ink - 1.0) * change;
                resolved.b = max(resolved.b, resolved.g + blue);
                return mix(original, resolved, strength);
            }
            """;
}
