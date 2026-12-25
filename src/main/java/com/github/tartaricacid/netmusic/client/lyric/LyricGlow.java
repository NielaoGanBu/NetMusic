package com.github.tartaricacid.netmusic.client.lyric;

import com.github.tartaricacid.netmusic.NetMusic;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * 歌词用到的着色器：字周围的光晕、有厚度的实心字、地上的倒影和光。
 */
final class LyricGlow {
    /**
     * 光最远照到字外面多少像素
     */
    private static final int MARGIN = 18;
    private static final float STRENGTH = 2.4f;
    /**
     * 英文字母是一像素粗的笔画，汉字只有半像素。同样算法下英文要亮好几倍，压下来才一致
     */
    private static final float THICK_STROKE = 0.26f;
    private static final int FONT_TEXTURE_SIZE = 256;
    private static final DepthStencilState TEST_ONLY = new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false);
    private static final RenderPipeline GRAYSCALE = pipeline("lyric_glow_grayscale", true, false);
    private static final RenderPipeline COLORED = pipeline("lyric_glow", false, false);
    /**
     * 立在地上的歌词用：会被前面的方块挡住
     */
    private static final RenderPipeline SOLID_GRAYSCALE = pipeline("lyric_glow_solid_grayscale", true, true);
    private static final RenderPipeline SOLID_COLORED = pipeline("lyric_glow_solid", false, true);
    /**
     * 实心字和倒影每个点要带的东西比游戏自带的格式多。各项放什么见 lyric_solid.vsh 和 lyric_mirror.vsh
     */
    private static final VertexFormat FORMAT = VertexFormat.builder(0)
            .addAttribute("Position", GpuFormat.RGB32_FLOAT)
            .addAttribute("Color", GpuFormat.RGBA8_UNORM)
            .addAttribute("UV0", GpuFormat.RG32_FLOAT)
            .addAttribute("UV1", GpuFormat.RG16_SINT)
            .addAttribute("UV2", GpuFormat.RG16_SINT)
            .addAttribute("UV3", GpuFormat.RG32_FLOAT)
            .addAttribute("Normal", GpuFormat.RGBA8_SNORM)
            .addAttribute("LineWidth", GpuFormat.R32_FLOAT)
            .build();
    private static final RenderPipeline BODY_GRAYSCALE = body("lyric_solid_grayscale", true);
    private static final RenderPipeline BODY_COLORED = body("lyric_solid", false);
    private static final RenderPipeline MIRROR_GRAYSCALE = mirror("lyric_mirror_grayscale", true);
    private static final RenderPipeline MIRROR_COLORED = mirror("lyric_mirror", false);
    private static final RenderType POOL = RenderType.create("netmusic_lyric_pool", RenderSetup.nonOitBuilder(start("lyric_pool", "lyric_pool", false)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withColorTargetState(new ColorTargetState(BlendFunction.ADDITIVE))
            .withDepthStencilState(TEST_ONLY)
            .build()).createRenderSetup());
    private static final Map<String, RenderType> TYPES = new HashMap<>();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final BooleanSupplier SHADER_PACK = shaderPack();

    private LyricGlow() {
    }

    private static RenderPipeline.Builder start(String name, String shader, boolean grayscale) {
        Identifier file = Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "core/" + shader);
        RenderPipeline.Builder builder = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "pipeline/" + name))
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withVertexShader(file)
                .withFragmentShader(file)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withCull(false);
        return grayscale ? builder.withShaderDefine("IS_GRAYSCALE") : builder;
    }

    private static RenderPipeline pipeline(String name, boolean grayscale, boolean solid) {
        RenderPipeline.Builder builder = start(name, "lyric_glow", grayscale)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                .withShaderDefine("MARGIN", (float) MARGIN)
                .withShaderDefine("STRENGTH", STRENGTH)
                .withVertexBinding(0, DefaultVertexFormat.ENTITY)
                .withColorTargetState(new ColorTargetState(BlendFunction.ADDITIVE));
        // 只看深度、不写深度，光不会挡住别的东西
        return (solid ? builder.withDepthStencilState(TEST_ONLY) : builder).build();
    }

    private static RenderPipeline body(String name, boolean grayscale) {
        return start(name, "lyric_solid", grayscale)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                .withVertexBinding(0, FORMAT)
                .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                .withDepthStencilState(DepthStencilState.DEFAULT)
                .build();
    }

    private static RenderPipeline mirror(String name, boolean grayscale) {
        return start(name, "lyric_mirror", grayscale)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                .withVertexBinding(0, FORMAT)
                .withColorTargetState(new ColorTargetState(BlendFunction.ADDITIVE))
                .withDepthStencilState(TEST_ONLY)
                .build();
    }

    /**
     * 开着光影包时，世界里的东西由光影包来画，这里的着色器用不了
     */
    static boolean available() {
        return !SHADER_PACK.getAsBoolean();
    }

    private static BooleanSupplier shaderPack() {
        if (!FabricLoader.getInstance().isModLoaded("iris")) {
            return () -> false;
        }
        try {
            Class<?> type = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object api = type.getMethod("getInstance").invoke(null);
            var method = type.getMethod("isShaderPackInUse");
            return () -> {
                try {
                    return (boolean) method.invoke(api);
                } catch (ReflectiveOperationException e) {
                    return true;
                }
            };
        } catch (ReflectiveOperationException e) {
            NetMusic.LOGGER.warn("Unknown Iris version, lyric glow is simplified");
            return () -> true;
        }
    }

    /**
     * @param color 光的颜色，不透明度是亮度
     * @param solid 会不会被方块挡住
     */
    static void submit(PoseStack pose, OrderedSubmitNodeCollector collector, Font font, String text, float x, float y, int color, boolean solid) {
        font.prepareText(text, x, y, -1, false, 0).visit(new Font.GlyphVisitor() {
            @Override
            public void acceptGlyph(TextRenderable.Styled glyph) {
                RenderType type = solid ? type(glyph, "glow_solid", SOLID_GRAYSCALE, SOLID_COLORED) : type(glyph, "glow", GRAYSCALE, COLORED);
                if (type != null) {
                    collector.submitCustomGeometry(pose, type, (last, consumer) -> quad(glyph, last, consumer, color));
                }
            }
        });
    }

    /**
     * 有厚度的实心字。正面在 z = 0，往后长 thick
     */
    static void solid(PoseStack pose, OrderedSubmitNodeCollector collector, Font font, String text, float x, float y, float thick, int color) {
        font.prepareText(text, x, y, -1, false, 0).visit(new Font.GlyphVisitor() {
            @Override
            public void acceptGlyph(TextRenderable.Styled glyph) {
                RenderType type = type(glyph, "solid", BODY_GRAYSCALE, BODY_COLORED);
                if (type != null) {
                    collector.submitCustomGeometry(pose, type, (last, consumer) -> box(glyph, last, consumer, thick, color));
                }
            }
        });
    }

    /**
     * 这些字在地上的倒影
     */
    static void mirror(Matrix4f plane, OrderedSubmitNodeCollector collector, Font font, String text, float x, float y, LyricFloor floor, float strength, int color) {
        font.prepareText(text, x, y, -1, false, 0).visit(new Font.GlyphVisitor() {
            @Override
            public void acceptGlyph(TextRenderable.Styled glyph) {
                RenderType type = type(glyph, "mirror", MIRROR_GRAYSCALE, MIRROR_COLORED);
                Bounds uv = bounds(glyph);
                if (type != null && uv != null) {
                    collector.submitCustomGeometry(new PoseStack(), type, (last, consumer) -> floor.mirror(plane, consumer,
                            glyph.left(), glyph.top(), glyph.right() - glyph.left(), glyph.bottom() - glyph.top(), uv, strength, color));
                }
            }
        });
    }

    static void pool(OrderedSubmitNodeCollector collector, LyricFloor floor, Vector3f offset, float[] lights, int color) {
        collector.submitCustomGeometry(new PoseStack(), POOL, (last, consumer) -> floor.pool(consumer, offset, lights, color));
    }

    private static @Nullable RenderType type(TextRenderable glyph, String use, RenderPipeline grayscale, RenderPipeline colored) {
        RenderType text = glyph.renderType(Font.DisplayMode.SEE_THROUGH);
        RenderSetup.TextureBinding texture = text.state.textures.get("Sampler0");
        if (texture == null) {
            return null;
        }
        return TYPES.computeIfAbsent(use + texture.location(), key -> RenderType.create("netmusic_lyric_" + use,
                RenderSetup.nonOitBuilder(text.name.contains("grayscale") ? grayscale : colored)
                        .withTexture("Sampler0", texture.location(), () -> RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))
                        .createRenderSetup()));
    }

    private static @Nullable Bounds bounds(TextRenderable glyph) {
        if (glyph.right() <= glyph.left() || glyph.bottom() <= glyph.top()) {
            return null;
        }
        Bounds uv = new Bounds();
        glyph.render(IDENTITY, uv, 0, false);
        return uv;
    }

    /**
     * 只画朝着眼睛的几个面，里面是什么由着色器算
     */
    private static void box(TextRenderable glyph, PoseStack.Pose pose, VertexConsumer consumer, float thick, int color) {
        Bounds uv = bounds(glyph);
        if (uv == null) {
            return;
        }
        int texture = glyph.textureView().getWidth(0);
        int tall = glyph.textureView().getHeight(0);
        int fromX = Math.round(uv.u0 * texture);
        int fromY = Math.round(uv.v0 * tall);
        int wide = Math.clamp(Math.round(uv.u1 * texture) - fromX, 1, 127);
        int high = Math.clamp(Math.round(uv.v1 * tall) - fromY, 1, 127);
        // 换到字自己的格子里：横竖一个像素是 1，整个厚度是 1
        Matrix4f cells = new Matrix4f(pose.pose()).translate(glyph.left(), glyph.top(), 0)
                .scale((glyph.right() - glyph.left()) / wide, (glyph.bottom() - glyph.top()) / high, -thick);
        Vector3f eye = cells.invertAffine(new Matrix4f()).transformPosition(new Vector3f());
        Vector3f at = new Vector3f();
        for (int face = 0; face < 6; face++) {
            int axis = face / 2;
            int far = face % 2;
            float limit = far == 0 ? 0 : axis == 0 ? wide : axis == 1 ? high : 1;
            float mine = eye.get(axis);
            if (far == 0 ? mine >= 0 : mine <= limit) {
                continue;
            }
            for (int corner = 0; corner < 4; corner++) {
                int one = corner == 1 || corner == 2 ? 1 : 0;
                int two = corner >= 2 ? 1 : 0;
                int cx = (axis == 0 ? far : one) * wide;
                int cy = (axis == 1 ? far : axis == 0 ? one : two) * high;
                int cz = axis == 2 ? far : two;
                cells.transformPosition(at.set(cx, cy, cz));
                consumer.addVertex(at.x, at.y, at.z)
                        .setColor(color)
                        .setUv(cx - eye.x, cy - eye.y)
                        .setUv1(cx, cy)
                        .setUv2(fromX, fromY)
                        .setUv3(cz - eye.z, cz)
                        .setNormal(wide / 127f, high / 127f, 0)
                        .setLineWidth(0);
            }
        }
    }

    private static void quad(TextRenderable glyph, PoseStack.Pose pose, VertexConsumer consumer, int color) {
        Bounds uv = bounds(glyph);
        if (uv == null) {
            return;
        }
        float width = glyph.right() - glyph.left();
        float height = glyph.bottom() - glyph.top();
        if ((uv.u1 - uv.u0) * FONT_TEXTURE_SIZE / width < 1.5f) {
            color = Math.round((color >>> 24) * THICK_STROKE) << 24 | color & 0xFFFFFF;
        }
        for (int corner = 0; corner < 4; corner++) {
            // 左上、左下、右下、右上
            boolean right = corner >= 2;
            boolean bottom = corner == 1 || corner == 2;
            float px = right ? width + MARGIN : -MARGIN;
            float py = bottom ? height + MARGIN : -MARGIN;
            consumer.addVertex(pose, glyph.left() + px, glyph.top() + py, 0)
                    .setColor(color)
                    .setUv(uv.u0, uv.v0)
                    .setUv1(Math.round(px / width * 1000), Math.round(py / height * 1000))
                    .setUv2(Math.round((uv.u1 - uv.u0) * 32768), Math.round((uv.v1 - uv.v0) * 32768))
                    .setNormal(width / 32, height / 32, 0);
        }
    }

    /**
     * 只记下一个字在图集里的范围
     */
    static final class Bounds implements VertexConsumer {
        float u0 = Float.MAX_VALUE;
        float v0 = Float.MAX_VALUE;
        float u1 = -Float.MAX_VALUE;
        float v1 = -Float.MAX_VALUE;

        @Override
        public VertexConsumer setUv(float u, float v) {
            u0 = Math.min(u0, u);
            v0 = Math.min(v0, v);
            u1 = Math.max(u1, u);
            v1 = Math.max(v1, v);
            return this;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int color) {
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv3(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setLineWidth(float width) {
            return this;
        }
    }
}
