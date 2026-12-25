#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
// 从这块地面反射出去，看到字上的哪里。除以 UV3.x 以后，0 到 1 是一个字宽（高）
layout(location = 2) in vec2 UV0;
// 这个字在图集里占多大，32768 为整张图
layout(location = 3) in ivec2 UV1;
// 这个字在图集里的左上角，32768 为整张图
layout(location = 4) in ivec2 UV2;
// y 是倒影有多糊（像素）
layout(location = 5) in vec2 UV3;
// xy 是这个字的宽高，32 像素为 1；z 是地面有多光滑
layout(location = 6) in vec3 Normal;
// 离字面还有多远，负数是在字的后面，照不到这一侧
layout(location = 7) in float LineWidth;

layout(location = 0) out vec4 glowColor;
layout(location = 1) out vec4 place;
layout(location = 2) flat out vec4 glyph;
layout(location = 3) flat out vec4 look;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    glowColor = Color;
    place = vec4(UV0, UV3.x, LineWidth);
    glyph = vec4(vec2(UV2), vec2(UV1)) / 32768.0;
    look = vec4(max(Normal.xy * 32.0, vec2(0.5)), UV3.y, Normal.z);
}
