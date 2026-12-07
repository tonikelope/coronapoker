/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import java.util.ArrayList;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL41C;

final class GdxTableShaders {
    private static final String FIRE_FRAGMENT = """
            #version 330 compatibility
            #ifdef GL_ES
            precision mediump float;
            #endif
            varying vec4 v_color;
            varying vec2 v_texCoords;
            uniform sampler2D u_texture;
            uniform float u_time;
            uniform float u_seed;
            uniform float u_alpha;
            uniform float u_bloom;
            uniform int u_fireFbmInputs;
            uniform int u_fireNoiseSteps;
            uniform int u_firePlumes;

            float hash(vec2 p) {
                return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
            }

            float noise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),
                        mix(hash(i + vec2(0.0, 1.0)),
                                hash(i + vec2(1.0, 1.0)), f.x), f.y);
            }

            float fbm(vec2 p) {
                float value = 0.0;
                float amplitude = 0.5;
                for (int octave = 0; octave < u_fireNoiseSteps; octave++) {
                    value += noise(p) * amplitude;
                    p = p * 2.03 + vec2(17.7, 9.2);
                    amplitude *= 0.5;
                }
                return value;
            }

            float plume(float x, float y, float centre, float width,
                    float height, float phase, vec3 sampleNoise) {
                float relativeY = clamp(y / height, 0.0, 1.35);
                float slowBend = sin(relativeY * 4.7 - u_time * 1.28 + phase)
                        * (0.022 + relativeY * 0.112);
                float turbulentBend = (sampleNoise.x - 0.5)
                        * (0.042 + relativeY * 0.27);
                float spine = centre + slowBend + turbulentBend;

                // Real flames do not converge towards a geometric apex. The
                // neck keeps a small, breathing radius and the noisy cap
                // erodes it into changing rounded forks instead of a triangle.
                float breathing = 0.82 + 0.25 * noise(vec2(relativeY * 4.4
                        - u_time * 1.72, phase * 2.7));
                float neck = 0.17 + 0.83
                        * pow(max(0.0, 1.0 - relativeY), 0.64);
                float scallop = 0.88 + 0.14 * sin(relativeY * 15.0
                        - u_time * 2.05 + phase * 1.9);
                float radius = width * neck * breathing * scallop;
                float distanceFromCore = abs(x - spine);
                float edgeNoise = sampleNoise.y;
                float edge = 1.0 - smoothstep(radius * (0.52
                        + edgeNoise * 0.13), radius + 0.035,
                        distanceFromCore);

                float capNoise = sampleNoise.z;
                float raggedCap = height + (capNoise - 0.5) * 0.23
                        - 0.075 * pow(distanceFromCore
                                / max(width, 0.01), 2.0);
                float cap = 1.0 - smoothstep(raggedCap - 0.105,
                        raggedCap + 0.035, y);

                float upper = smoothstep(0.54, 0.96, relativeY);
                float forkSide = sin((x - spine) * 15.0 + phase
                        + edgeNoise * 4.0);
                float fork = smoothstep(0.18, 0.82,
                        noise(vec2(x * 9.3 + phase,
                                y * 10.6 - u_time * 3.05))
                                + forkSide * 0.12);
                float breakup = mix(1.0, fork, upper * 0.78);
                return edge * cap * breakup;
            }

            void main() {
                vec2 uv = vec2(v_texCoords.x, 1.0 - v_texCoords.y);
                float y = clamp(uv.y, 0.0, 1.0);
                float x = (uv.x - 0.5) * 2.0;
                float seedA = sin(u_seed * 1.71);
                float seedB = sin(u_seed * 2.93 + 1.4);
                float seedC = sin(u_seed * 4.17 + 3.1);

                float leftHeight = 0.58 + 0.20 * (0.5 + 0.5
                        * sin(u_time * 1.21 + u_seed * 2.1));
                float centreHeight = 0.70 + 0.24 * (0.5 + 0.5
                        * sin(u_time * 0.93 + u_seed * 3.7));
                float rightHeight = 0.52 + 0.27 * (0.5 + 0.5
                        * sin(u_time * 1.47 + u_seed * 1.3));
                vec4 centers = vec4(-0.43 + seedA * 0.07, seedB * 0.08,
                    0.42 + seedC * 0.06, -0.13 + seedC * 0.18);
            vec4 widths = vec4(0.50, 0.56, 0.46, 0.24);
            vec4 heights = vec4(leftHeight, centreHeight, rightHeight, 0.88 + seedA * 0.07);
            vec4 phases = vec4(1.2 + u_seed, 5.4 + u_seed * 0.7,
                    9.1 + u_seed * 1.3, 13.7 + u_seed * 0.5);
            vec4 plumes = vec4(0.0);
            vec3 tailNoise = vec3(0.0);
            for (int i = 0; i <= u_firePlumes; i++) {
                bool tail = i == u_firePlumes;
                vec2 sites[3];
                if (tail) {
                    sites[0] = vec2(x * 3.1 + u_seed, y * 5.0 - u_time * 2.15);
                    sites[1] = vec2(x * 5.3 + u_seed * 0.8, y * 7.6 - u_time * 3.25);
                    sites[2] = vec2(x * 2.7 + u_seed * 1.9, y * 3.7 - u_time * 0.62);
                } else {
                    float relativeY = clamp(y / heights[i], 0.0, 1.35);
                    float phase = phases[i];
                    sites[0] = vec2(relativeY * 3.1 - u_time * 0.76, phase + u_seed);
                    sites[1] = vec2(x * 8.2 + phase, y * 9.7 - u_time * 2.55);
                    sites[2] = vec2(x * 5.8 + phase, -u_time * 1.86 + phase);
                }
                vec3 values = vec3(0.0);
                for (int request = 0; request < u_fireFbmInputs; request++) {
                    values[request] = fbm(sites[request]);
                }
                if (tail) tailNoise = values;
                else plumes[i] = plume(x, y, centers[i], widths[i], heights[i], phases[i], values);
            }
            float left = plumes.x;
            float centre = plumes.y;
            float right = plumes.z;
            float sideTongue = plumes.w;

            float bedNoise = tailNoise.x;
                float bed = (1.0 - smoothstep(0.68 + bedNoise * 0.17,
                        1.03, abs(x)))
                        * (1.0 - smoothstep(0.08, 0.32, y));
                float flame = max(max(left, centre), max(right, sideTongue));
                flame = max(flame, bed * (0.78 + bedNoise * 0.22));
                flame *= smoothstep(0.0, 0.045, y);

                float upwardNoise = tailNoise.y;
                float holes = smoothstep(0.73, 0.91, upwardNoise)
                        * smoothstep(0.18, 0.82, y);
                flame *= 1.0 - holes * (0.52 - u_bloom * 0.30);

                float localFuel = max(max(left, centre), max(right,
                        sideTongue));
                float heat = clamp(localFuel * (1.16 - y * 0.70)
                        + bed * 0.48, 0.0, 1.0);
                vec3 colour = mix(vec3(0.34, 0.004, 0.001),
                        vec3(0.98, 0.075, 0.002),
                        smoothstep(0.04, 0.34, flame));
                colour = mix(colour, vec3(1.0, 0.48, 0.008),
                        smoothstep(0.24, 0.68, heat));
                colour = mix(colour, vec3(1.0, 0.88, 0.31),
                        smoothstep(0.62, 0.91, heat));
                colour = mix(colour, vec3(1.0, 0.97, 0.76),
                        smoothstep(0.88, 1.0, heat) * (1.0 - y));

                float smokeNoise = tailNoise.z;
                float smoke = smoothstep(0.57, 0.83, smokeNoise)
                        * smoothstep(0.57, 0.82, y)
                        * (1.0 - smoothstep(0.94, 1.0, y))
                        * (1.0 - smoothstep(0.08, 0.38, flame));
                vec3 smokeColour = mix(vec3(0.075, 0.057, 0.048),
                        vec3(0.19, 0.13, 0.09), smokeNoise);

                float alpha = max(flame * (0.82 + upwardNoise * 0.18),
                        smoke * 0.14 * (1.0 - u_bloom));
                if (u_bloom > 0.5) {
                    colour = vec3(1.0, 0.17, 0.006);
                    alpha = smoothstep(0.03, 0.55, flame) * 0.19;
                } else {
                    colour = mix(smokeColour, colour,
                            smoothstep(0.0, 0.14, flame));
                }
                alpha *= texture2D(u_texture, v_texCoords).a
                        * v_color.a * u_alpha;
                if (alpha <= 0.006) discard;
                gl_FragColor = vec4(colour, alpha);
            }
            """;

    private GdxTableShaders() { }

    static boolean optimized() {
        var caps = GL.getCapabilities();
        return caps.OpenGL41 && caps.GL_ARB_compatibility;
    }

    static ShaderProgram create(String vertex, String fragment) {
        String optimized = filteredArtwork(fragment);
        ShaderProgram program = new ShaderProgram(vertex, optimized);
        if (optimized == fragment) return program;
        if (!program.isCompiled()) {
            program.dispose();
            return new ShaderProgram(vertex, fragment);
        }
        int location = program.getUniformLocation(TAPS);
        if (location >= 0) GL41C.glProgramUniform1i(program.getHandle(), location, 16);
        return program;
    }

    static ShaderProgram fire(String vertex, String original) {
        if (optimized()) {
            ShaderProgram program = new ShaderProgram(vertex, FIRE_FRAGMENT);
            if (program.isCompiled()) {
                GL41C.glProgramUniform1i(program.getHandle(), program.getUniformLocation("u_firePlumes"), 4);
                GL41C.glProgramUniform1i(program.getHandle(), program.getUniformLocation("u_fireNoiseSteps"), 4);
                GL41C.glProgramUniform1i(program.getHandle(), program.getUniformLocation("u_fireFbmInputs"), 3);
                return program;
            }
            program.dispose();
        }
        return new ShaderProgram(vertex, original);
    }

    private static final String TAPS = "u_artworkTapCount";
    private static final Pattern PROJECTED = Pattern.compile("resolved \\+= texture2D\\(image, uv \\+ dx \\* \\(([-.0-9]+)\\) \\+ dy \\* \\(([-.0-9]+)\\), bias\\);");
    private static final Pattern FLAT = Pattern.compile("resolved \\+= texture2D\\(artwork, uv ([+-]) uvDx \\* ([.0-9]+) ([+-]) uvDy \\* ([.0-9]+), lodBias\\);");

    private static String filteredArtwork(String source) {
        if (!optimized() || !source.contains("vec4 sampleProjectedCard(")) return source;
        String out = replaceTaps(source, PROJECTED, "image", "dx", "dy", "bias", "projectedTaps");
        out = replaceTaps(out, FLAT, "artwork", "uvDx", "uvDy", "lodBias", "flatTaps");
        return (out.startsWith("#version") ? "" : "#version 120\n")
                + out.replace("uniform float u_tableArtworkLodOffset;", "uniform float u_tableArtworkLodOffset;\nuniform int " + TAPS + ";");
    }

    private static String replaceTaps(String source, Pattern pattern, String image, String dx, String dy,
            String bias, String name) {
        var matches = pattern.matcher(source).results().toList();
        if (matches.isEmpty()) return source;
        if (matches.size() != 16) throw new AssertionError("Unexpected sample count " + matches.size());
        var positions = new ArrayList<String>(16);
        for (MatchResult match : matches) {
            String x = pattern == PROJECTED ? match.group(1) : match.group(1) + match.group(2);
            String y = pattern == PROJECTED ? match.group(2) : match.group(3) + match.group(4);
            positions.add("vec2(" + x + ", " + y + ")");
        }
        String loop = "const vec2 " + name + "[16] = vec2[16](" + String.join(", ", positions) + ");\n"
                + "for (int tap = 0; tap < " + TAPS + "; tap++) {\n"
                + "    vec2 offset = " + name + "[tap];\n"
                + "    resolved += texture2D(" + image + ", uv + " + dx + " * offset.x + " + dy
                + " * offset.y, " + bias + ");\n" + "}\n";
        return source.substring(0, matches.get(0).start()) + loop + source.substring(matches.get(matches.size() - 1).end());
    }

}
