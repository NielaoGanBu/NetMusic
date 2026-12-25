#version 330
#extension GL_ARB_separate_shader_objects : require

// 把一个字当成光源，算出它周围每一点有多亮。贴着字的一圈窄而亮，外面几层越来越宽、越来越淡。

uniform sampler2D Sampler0;

layout(location = 0) in vec4 glowColor;
layout(location = 1) in vec2 place;
layout(location = 2) flat in vec4 glyph;
layout(location = 3) flat in vec2 glyphSize;

layout(location = 0) out vec4 fragColor;

const float TAU = 6.2831853;

float ink(vec2 at) {
    vec4 texel = texture(Sampler0, glyph.xy + at * glyph.zw);
#ifdef IS_GRAYSCALE
    return texel.r;
#else
    return texel.a;
#endif
}

float spot(float squared, float sigma) {
    float twice = 2.0 * sigma * sigma;
    return exp(-squared / twice) / (0.5 * TAU * twice);
}

void main() {
    vec2 outside = max(max(-place, place - 1.0), 0.0) * glyphSize;
    float away = length(outside);
    float edge = 1.0 - smoothstep(MARGIN * 0.35, MARGIN, away);
    if (edge <= 0.0) {
        discard;
    }

    float wide = 0.0;
    for (int i = 0; i < 16; i++) {
        vec2 at = (vec2(i % 4, i / 4) + 0.5) / 4.0;
        vec2 d = (place - at) * glyphSize;
        float squared = dot(d, d);
        wide += ink(at) * (spot(squared, 3.2) * 0.9 + spot(squared, 7.5) * 1.5);
    }
    float light = wide / 16.0;

    float close = 1.0 - smoothstep(3.5, 5.5, away);
    if (close > 0.0) {
        float narrow = 0.0;
        for (int i = 0; i < 64; i++) {
            vec2 at = (vec2(i % 8, i / 8) + 0.5) / 8.0;
            vec2 d = (place - at) * glyphSize;
            float squared = dot(d, d);
            narrow += ink(at) * (spot(squared, 0.75) * 0.45 + spot(squared, 1.7) * 0.75);
        }
        light += narrow / 64.0 * close;
    }

    light *= glyphSize.x * glyphSize.y * edge * edge;
    vec3 color = 1.0 - exp(-light * pow(glowColor.rgb, vec3(1.25)) * glowColor.a * STRENGTH);
    // 屏幕只有 256 级亮度，最外圈会断成一环一环的，加一点颗粒盖过去
    float grain = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(floor(color * 255.0 + grain) / 255.0, 0.0);
}
