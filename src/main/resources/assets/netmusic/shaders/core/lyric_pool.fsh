#version 330
#extension GL_ARB_separate_shader_objects : require

// 歌词照在地上的一片光。亮度在程序里算好，这里只加一点颗粒，免得断成一环一环的

layout(location = 0) in vec4 light;

layout(location = 0) out vec4 fragColor;

void main() {
    float grain = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(floor(light.rgb * light.a * 255.0 + grain) / 255.0, 0.0);
}
