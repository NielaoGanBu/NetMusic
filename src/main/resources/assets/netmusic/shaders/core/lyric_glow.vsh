#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
// 这个字在字体图集里的左上角
layout(location = 2) in vec2 UV0;
// 相对这个字的位置，1000 为一个字宽（高）
layout(location = 3) in ivec2 UV1;
// 这个字在图集里占多大，32768 为整张图
layout(location = 4) in ivec2 UV2;
// xy 是这个字的宽高，32 像素为 1
layout(location = 5) in vec3 Normal;

layout(location = 0) out vec4 glowColor;
layout(location = 1) out vec2 place;
layout(location = 2) flat out vec4 glyph;
layout(location = 3) flat out vec2 glyphSize;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    glowColor = Color;
    place = vec2(UV1) / 1000.0;
    glyph = vec4(UV0, vec2(UV2) / 32768.0);
    glyphSize = max(Normal.xy * 32.0, vec2(0.5));
}
