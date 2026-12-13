/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
package com.tonikelope.coronapoker.gdx;

import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.graphics.VertexAttribute;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.Disposable;

/** Peels a thin adhesive cover back from its upper-left corner. */
final class GdxRabbitPeel implements Disposable {

    private static final int STRIPS = 64;
    private static final float GUARD = CoronaPokerGdxTable.cardEdgeGuardUv();

    // Keep a single event clock. A short lead between neighbours gives
    // separate corners a breakaway without extending the reveal barrier.
    static float progress(float elapsed, int order, int count) {
        float lead = .035f;
        return MathUtils.clamp((elapsed - order * lead) / (1f - (count - 1) * lead), 0f, 1f);
    }

    // The adhesion line cannot travel backwards. It stops before the
    // flexible end settles. All lengths are fractions of the card width.
    static float front(float progress) {
        float t = MathUtils.clamp(progress / .93f, 0f, 1f);
        // Carry the peel just past the midpoint so even a two-digit
        // index clears the flap in the shallowest board projection.
        return 1.06f * t * (1.12f + t * (.76f - .88f * t));
    }

    private static float smooth(float t) {
        t = MathUtils.clamp(t, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    static void setProfile(ShaderProgram shader, float progress) {
        float peeled = front(progress);
        float release = smooth((progress - .55f) / .37f);
        float settle = smooth((progress - .87f) / .13f);
        float radius = .042f + .098f * peeled - .035f * release + .006f * settle;
        float angle = 2.64f + .49f * release - .025f * settle;
        float tipCurl = .46f - .43f * release + .16f * settle;
        shader.setUniformf("u_peel", peeled, radius, angle, tipCurl);
    }

    static final String VERTEX_SHADER = """
            attribute vec3 a_texCoord0;
            uniform mat4 u_projTrans;
            uniform vec2 u_center;
            uniform vec2 u_size;
            uniform vec4 u_peel;
            uniform float u_overhead;
            varying vec2 v_texCoords;
            varying vec4 v_surface;
            varying vec3 v_shadow;

            void main() {
                float aspect = u_size.y / u_size.x;
                vec2 axis = normalize(vec2(1.0, 1.0 / aspect));
                vec2 point = a_texCoord0.xy * vec2(1.0, aspect);
                float distance = u_peel.x * axis.x - dot(point, axis);
                float radius = u_peel.y;
                float arc = min(max(0.0, distance) / radius, u_peel.z);
                float tail = max(0.0, distance - radius * u_peel.z);

                // Two tangent circular arcs. The second curves gently back
                // towards the pull, keeping the length of the loose film.
                float halfTurn = .5 * tail * u_peel.w;
                float chord = tail * (1.0 - halfTurn * halfTurn / 6.0);
                float along = radius * sin(arc) + chord * cos(arc - halfTurn);
                float lift = radius * (1.0 - cos(arc)) + chord * sin(arc - halfTurn);
                float angle = arc - 2.0 * halfTurn;
                v_texCoords = a_texCoord0.xy;
                v_surface = vec4(lift, cos(angle), sin(angle), a_texCoord0.z);

                // Invert the projected tangent of the free end to locate
                // the soft shadow it casts onto the still-adhered artwork.
                vec2 light = vec2(.32, .42);
                float bendHeight = radius * (1.0 - cos(u_peel.z));
                vec2 start = light * bendHeight - axis * radius * sin(u_peel.z);
                vec2 ray = light * sin(u_peel.z) - axis * cos(u_peel.z);
                float s = (-distance - dot(start, axis)) / dot(ray, axis);
                vec2 source = point - start - ray * s - axis * (radius * u_peel.z + s);
                v_shadow = vec3(source, distance);

                if (a_texCoord0.z < .5) {
                    point += axis * (max(0.0, distance) - along);
                } else {
                    lift = 0.0;
                }
                vec2 offset = (point - vec2(.5, aspect * .5)) * vec2(1.0, -1.0);
                offset = mix(offset, offset * (1.0 + .13 * lift)
                        + vec2(.025, .10) * lift, u_overhead);
                gl_Position = u_projTrans * vec4(u_center + offset * u_size.x,
                        (1.0 - u_overhead) * lift * u_size.x, 1.0);
            }
            """;

    // Evaluated after the same antialiased contour used by the board.
    static final String SURFACE = """
                float radius = u_peel.y;
                float d = v_shadow.z;
                float attached = smoothstep(.015, .18, u_peel.x);
                if (v_surface.w > .5) {
                    // Occlusion immediately under the lifted lip on the card.
                    float falloff = smoothstep(.75, 1.95, d / radius);
                    float shade = .36 * attached * (1.0 - falloff);
                    gl_FragColor = vec4(.018, .014, .012, shade * rounded * u_opacity);
                    return;
                }
                vec4 covered = sampleCardArtwork(u_texture, v_texCoords);
                float lift = v_surface.x;
                float cosine = v_surface.y;
                float sine = v_surface.z;
                vec3 surface;
                if (gl_FrontFacing) {
                    float blur = .48 * radius + .085 * max(0.0, -d);
                    float shadow = smoothstep(-blur, blur, min(v_shadow.x, v_shadow.y))
                            * (1.0 - smoothstep(-.02, .10, d));
                    float diffuse = (.78 + .22 * cosine) * (1.0 - .38 * attached * shadow);
                    // The lacquer picks up a narrow travelling highlight.
                    float line = max(0.0, 1.0 - 20.0 * (sine - .37) * (sine - .37));
                    float grazing = 1.0 - smoothstep(.0, .34, abs(cosine));
                    surface = covered.rgb * diffuse + vec3(.145 * line * line + .48 * grazing);
                } else {
                    // The matte underside is cool in the roll and picks up
                    // more light along the thin cut edge.
                    float edge = cardDistanceAt(cardCorner(v_texCoords - .5));
                    float rim = smoothstep(-.008, -.001, edge);
                    float open = smoothstep(.04, .31, lift);
                    float light = .47 + .34 * open - .14 * cosine;
                    vec3 adhesive = mix(vec3(.92, .94, .98), vec3(1.0, .988, .958), open);
                    surface = adhesive * light + vec3(.13 * rim);
                }
                vec4 pixel = vec4(surface, covered.a * rounded * u_opacity);
                pixel.rgb = mix(pixel.rgb, u_highlight.rgb, u_highlight.a);
                if (pixel.a <= 0.001) discard;
                gl_FragColor = pixel;
            }
            """;

    private final Mesh mesh;

    GdxRabbitPeel() {
        int stride = STRIPS + 1;
        // One flat contact quad first, then the curled sticker in the same draw.
        int vertexCount = 4 + stride * stride;
        float[] vertices = new float[vertexCount * 3];
        int coordinate = 0;
        for (int i = 0; i < 4; i++) {
            vertices[coordinate++] = i & 1;
            vertices[coordinate++] = i < 2 ? 0f : 1f;
            vertices[coordinate++] = 1f;
        }
        for (int row = 0; row <= STRIPS; row++) {
            for (int column = 0; column <= STRIPS; column++) {
                vertices[coordinate++] = column * (1f + 2f * GUARD) / STRIPS - GUARD;
                vertices[coordinate++] = row * (1f + 2f * GUARD) / STRIPS - GUARD;
                vertices[coordinate++] = 0f;
            }
        }
        short[] indices = new short[(1 + STRIPS * STRIPS) * 6];
        int index = quad(indices, 0, 0, 2);
        // Paint from the anchored area toward the free corner. The lifted
        // surface stays above the attached part even in a depthless card FBO.
        for (int diagonal = 2 * (STRIPS - 1); diagonal >= 0; diagonal--) {
            for (int row = Math.max(0, diagonal - STRIPS + 1);
                    row <= Math.min(STRIPS - 1, diagonal); row++) {
                int column = diagonal - row;
                index = quad(indices, index, 4 + row * stride + column, stride);
            }
        }
        mesh = new Mesh(true, vertexCount, indices.length,
                new VertexAttribute(VertexAttributes.Usage.TextureCoordinates,
                        3, ShaderProgram.TEXCOORD_ATTRIBUTE + "0"));
        mesh.setVertices(vertices);
        mesh.setIndices(indices);
    }

    private static int quad(short[] indices, int index, int topLeft, int stride) {
        // Split parallel to the adhesion line. Both ends of the shared
        // diagonal have exactly the same bend and height.
        int bottomLeft = topLeft + stride;
        indices[index++] = (short) topLeft;
        indices[index++] = (short) bottomLeft;
        indices[index++] = (short) (topLeft + 1);
        indices[index++] = (short) (topLeft + 1);
        indices[index++] = (short) bottomLeft;
        indices[index++] = (short) (bottomLeft + 1);
        return index;
    }

    void draw(ShaderProgram shader) {
        mesh.render(shader, GL20.GL_TRIANGLES);
    }

    @Override
    public void dispose() {
        mesh.dispose();
    }
}
