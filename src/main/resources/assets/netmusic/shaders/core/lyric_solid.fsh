#version 330
#extension GL_ARB_separate_shader_objects : require

// 把一个字当成有厚度的实心块：从看进去的那一点出发，一个像素一个像素往里走，碰到笔画就停。
// 碰到的是正面、背面还是侧壁，颜色不一样。

uniform sampler2D Sampler0;

layout(location = 0) in vec4 glowColor;
layout(location = 1) in vec3 entry;
layout(location = 2) in vec3 ray;
layout(location = 3) flat in ivec4 glyph;

layout(location = 0) out vec4 fragColor;

const vec3 FRONT = vec3(1.0, 0.965, 0.933);

bool ink(ivec2 cell) {
    vec4 texel = texelFetch(Sampler0, glyph.xy + cell, 0);
#ifdef IS_GRAYSCALE
    return texel.r > 0.5;
#else
    return texel.a > 0.5;
#endif
}

void main() {
    vec3 way = ray;
    way.x = abs(way.x) < 1e-5 ? 1e-5 : way.x;
    way.y = abs(way.y) < 1e-5 ? 1e-5 : way.y;
    way.z = abs(way.z) < 1e-5 ? 1e-5 : way.z;
    vec2 size = vec2(glyph.zw);
    vec2 at = clamp(entry.xy + sign(way.xy) * 1e-3, vec2(1e-3), size - 1e-3);
    ivec2 cell = ivec2(floor(at));
    ivec2 pace = ivec2(sign(way.xy));
    vec2 each = 1.0 / abs(way.xy);
    vec2 next = (vec2(cell) + max(vec2(pace), 0.0) - entry.xy) / way.xy;
    float last = (way.z > 0.0 ? 1.0 - entry.z : -entry.z) / way.z;
    // 0 左右的壁，1 上下的壁，2 正面或背面
    int side = entry.z < 1e-3 || entry.z > 0.999 ? 2 : at.x < 0.01 || at.x > size.x - 0.01 ? 0 : 1;
    float gone = 0.0;
    bool hit = false;
    for (int i = 0; i < 64; i++) {
        if (cell.x < 0 || cell.y < 0 || cell.x >= glyph.z || cell.y >= glyph.w) {
            break;
        }
        if (ink(cell)) {
            hit = true;
            break;
        }
        side = next.x < next.y ? 0 : 1;
        gone = next[side];
        if (gone >= last) {
            break;
        }
        next[side] += each[side];
        cell[side] += pace[side];
    }
    if (!hit) {
        discard;
    }

    float depth = clamp(entry.z + way.z * gone, 0.0, 1.0);
    vec3 color;
    if (side == 2) {
        color = depth < 0.5 ? FRONT : glowColor.rgb * 0.55;
    } else {
        // 上面的壁亮，下面的暗；越靠后离正面的光越远
        float light = side == 0 ? 0.62 : way.y > 0.0 ? 0.85 : 0.42;
        color = mix(glowColor.rgb, FRONT, 0.18) * light * mix(1.0, 0.55, depth);
    }
    fragColor = vec4(color, glowColor.a);
}
