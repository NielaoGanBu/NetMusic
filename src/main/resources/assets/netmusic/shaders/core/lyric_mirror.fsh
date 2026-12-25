#version 330
#extension GL_ARB_separate_shader_objects : require

// 地面上的倒影：按镜面反射找到对应字上的哪一点，再按地面的粗糙程度抹开。

uniform sampler2D Sampler0;

layout(location = 0) in vec4 glowColor;
layout(location = 1) in vec4 place;
layout(location = 2) flat in vec4 glyph;
layout(location = 3) flat in vec4 look;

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

void main() {
    if (place.z <= 0.0 || place.w <= 0.0) {
        discard;
    }
    vec2 at = place.xy / place.z;
    vec2 size = look.xy;
    float blur = look.z;
    vec2 outside = max(max(-at, at - 1.0), 0.0) * size;
    if (dot(outside, outside) > blur * blur * 6.25) {
        discard;
    }
    float light = 0.0;
    float twice = 2.0 * blur * blur;
    for (int i = 0; i < 64; i++) {
        vec2 from = (vec2(i % 8, i / 8) + 0.5) / 8.0;
        vec2 d = (at - from) * size;
        light += ink(from) * exp(-dot(d, d) / twice);
    }
    light *= size.x * size.y / 64.0 / (0.5 * TAU * twice);

    vec3 color = mix(pow(glowColor.rgb, vec3(1.2)), vec3(1.0, 0.97, 0.94), look.w * 0.55);
    color = (1.0 - exp(-light * mix(1.6, 3.4, look.w))) * color * glowColor.a;
    // 加一点颗粒，免得断成一环一环的
    float grain = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(floor(color * 255.0 + grain) / 255.0, 0.0);
}
