#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
// 从眼睛到这一点的方向，和 UV3.x 合起来是三个数。横竖按字的像素，前后按厚度
layout(location = 2) in vec2 UV0;
// 这一点在字上的第几个像素
layout(location = 3) in ivec2 UV1;
// 这个字从图集的哪个像素开始
layout(location = 4) in ivec2 UV2;
// y 是这一点有多深：0 是正面，1 是背面
layout(location = 5) in vec2 UV3;
// xy 是这个字宽高多少像素
layout(location = 6) in vec3 Normal;

layout(location = 0) out vec4 glowColor;
layout(location = 1) out vec3 entry;
layout(location = 2) out vec3 ray;
layout(location = 3) flat out ivec4 glyph;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    glowColor = Color;
    entry = vec3(vec2(UV1), UV3.y);
    ray = vec3(UV0, UV3.x);
    glyph = ivec4(UV2, ivec2(round(Normal.xy * 127.0)));
}
