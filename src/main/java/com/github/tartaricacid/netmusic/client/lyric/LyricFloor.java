package com.github.tartaricacid.netmusic.client.lyric;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * 一句歌词附近的地面：字照在上面的光，还有倒影。
 * 光是漫反射，哪种地面都有；倒影越光滑的地面越清楚，水和冰上能看出字来。
 */
final class LyricFloor {
    /**
     * 每格地面分成几份算光
     */
    private static final int CELLS = 3;
    private static final int POINTS = CELLS + 1;
    private static final float LIFT = 0.012f;
    private static final int BELOW = 6;
    private static final int MAX_RADIUS = 9;
    /**
     * 字离得高时，粗糙地面上的倒影每过这么多格只剩三分之一；离得低时有上限，不会越低越亮
     */
    private static final float FADE = 1.1f;
    /**
     * 地面最多被照亮到几成，很多字挤在一起也不会更亮
     */
    private static final float BRIGHTEST = 0.3f;

    /**
     * @param gloss 有多光滑，0 是泥土，1 是水面
     * @param tint  地面本身的颜色
     */
    private record Tile(int x, int z, float top, float gloss, int tint) {
    }

    private final List<Tile> tiles = new ArrayList<>();
    /**
     * 第几个点被第几个字照得多亮
     */
    private final float[] weights;
    private final int glyphs;
    /**
     * 坐标都从这里算起，离世界中心很远时也不丢精度
     */
    final BlockPos origin;

    /**
     * @param at     字的底边中点
     * @param lights 每个字在世界里的位置
     * @param size   一个字有多大（格）
     */
    LyricFloor(ClientLevel level, Vec3 at, Vec3 toward, float half, List<Vec3> lights, float size) {
        origin = BlockPos.containing(at);
        glyphs = lights.size();
        int radius = Math.min(Mth.ceil(half) + 3, MAX_RADIUS);
        // 倒影在字和人之间，往人那边多算一点
        int shiftX = (int) Math.round(toward.x * 2);
        int shiftZ = (int) Math.round(toward.z * 2);
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                Tile tile = scan(level, x + shiftX, z + shiftZ);
                if (tile != null) {
                    tiles.add(tile);
                }
            }
        }
        weights = new float[tiles.size() * POINTS * POINTS * glyphs];
        int next = 0;
        for (Tile tile : tiles) {
            for (int i = 0; i < POINTS * POINTS; i++) {
                double x = origin.getX() + tile.x + (i % POINTS) / (double) CELLS;
                double z = origin.getZ() + tile.z + (i / POINTS) / (double) CELLS;
                double y = origin.getY() + tile.top;
                double outward = Math.hypot(x - at.x - toward.x * 2, z - at.z - toward.z * 2) / radius;
                // 只算到这么远，到边上要淡没，不然地上有一条线
                double edge = Mth.square(Math.max(1 - outward * outward, 0));
                for (Vec3 light : lights) {
                    double up = light.y - y;
                    if (up > 0) {
                        up += 0.1;
                        // 字是一片光，不是一个点：离地比字的大小还近时，不会越近越亮
                        double squared = (light.x - x) * (light.x - x) + (light.z - z) * (light.z - z) + up * up + size * size;
                        weights[next] = (float) (edge * up / (squared * Math.sqrt(squared)));
                    }
                    next++;
                }
            }
        }
    }

    private Tile scan(ClientLevel level, int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean open = false;
        for (int y = 1; y >= -BELOW; y--) {
            BlockState state = level.getBlockState(pos.setWithOffset(origin, x, y, z));
            VoxelShape shape = state.getCollisionShape(level, pos);
            if (shape.isEmpty()) {
                // 一层雪没有碰撞，但看得见
                shape = state.getVisualShape(level, pos, CollisionContext.empty());
            }
            FluidState fluid = state.getFluidState();
            if (shape.isEmpty() && fluid.isEmpty()) {
                open = true;
                continue;
            }
            if (!open) {
                return null;
            }
            int tint = state.getMapColor(level, pos).col;
            if (shape.isEmpty()) {
                return new Tile(x, z, y + fluid.getHeight(level, pos), 1, tint);
            }
            return LyricGround.flat(shape) ? new Tile(x, z, (float) (y + shape.max(Direction.Axis.Y)), gloss(state), tint) : null;
        }
        return null;
    }

    private static float gloss(BlockState state) {
        String name = state.getBlock().getDescriptionId();
        if (state.is(BlockTags.ICE) || state.is(BlockTags.IMPERMEABLE)) {
            return 0.9f;
        }
        if (named(name, "raw_", "powder", "ore")) {
            return 0;
        }
        if (state.is(BlockTags.COPPER) || named(name, "polished", "smooth", "glazed", "quartz", "obsidian", "iron_block", "gold_block", "diamond_block", "emerald_block", "netherite_block")) {
            return 0.7f;
        }
        if (named(name, "concrete", "tiles", "bricks")) {
            return 0.45f;
        }
        return state.is(BlockTags.PLANKS) ? 0.25f : 0;
    }

    private static boolean named(String name, String... parts) {
        for (String part : parts) {
            if (name.contains(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param offset origin 相对眼睛在哪
     * @param lights 每个字现在多亮
     */
    void pool(VertexConsumer consumer, Vector3f offset, float[] lights, int color) {
        float[] shade = new float[POINTS * POINTS];
        int next = 0;
        for (Tile tile : tiles) {
            float most = 0;
            for (int i = 0; i < shade.length; i++) {
                float sum = 0;
                for (int glyph = 0; glyph < glyphs; glyph++) {
                    sum += weights[next++] * lights[glyph];
                }
                shade[i] = sum;
                most = Math.max(most, sum);
            }
            if (most < 0.006f) {
                continue;
            }
            float y = offset.y + tile.top + LIFT;
            for (int i = 0; i < CELLS; i++) {
                for (int j = 0; j < CELLS; j++) {
                    point(consumer, offset, tile, y, i, j, shade, color);
                    point(consumer, offset, tile, y, i, j + 1, shade, color);
                    point(consumer, offset, tile, y, i + 1, j + 1, shade, color);
                    point(consumer, offset, tile, y, i + 1, j, shade, color);
                }
            }
        }
    }

    private static void point(VertexConsumer consumer, Vector3f offset, Tile tile, float y, int i, int j, float[] shade, int color) {
        float light = shade[j * POINTS + i];
        // 光滑的地面主要是倒影，漫反射少一些
        light *= 1 - tile.gloss * 0.6f;
        consumer.addVertex(offset.x + tile.x + i / (float) CELLS, y, offset.z + tile.z + j / (float) CELLS)
                .setColor(lit(light, color >> 16 & 255, tile.tint >> 16 & 255), lit(light, color >> 8 & 255, tile.tint >> 8 & 255), lit(light, color & 255, tile.tint & 255), 255);
    }

    private static int lit(float light, int color, int tint) {
        float shown = color / 255f * (0.4f + 0.6f * tint / 255f);
        return (int) (255 * BRIGHTEST * (1 - (float) Math.exp(-light * shown / BRIGHTEST)));
    }

    /**
     * 一个字的倒影。眼睛在原点，对每格地面算出反射以后看到字面上的哪里
     *
     * @param plane 这个字怎么摆的
     * @param color 不透明度是字现在多亮
     */
    void mirror(Matrix4f plane, VertexConsumer consumer, float left, float top, float width, float height, LyricGlow.Bounds uv, float strength, int color) {
        Vector3f corner = plane.transformPosition(new Vector3f(left, top, 0));
        Vector3f right = plane.transformDirection(new Vector3f(width, 0, 0));
        Vector3f down = plane.transformDirection(new Vector3f(0, height, 0));
        float pixel = down.length() / height;
        if (pixel < 1e-5f || right.lengthSquared() < 1e-9f) {
            return;
        }
        float middle = corner.y + right.y / 2 + down.y / 2;
        Vector3f offset = floorOffset;
        float[] u = new float[4];
        float[] v = new float[4];
        float[] w = new float[4];
        float[] ahead = new float[4];
        for (Tile tile : tiles) {
            float ground = offset.y + tile.top;
            float high = middle - ground;
            if (high <= 0 || ground >= 0) {
                continue;
            }
            // 粗糙的地面只反光；光滑的地面连字本身也照得出来，白天也看得见
            // 地面本来就很白时，倒影再亮就晃眼了
            float pale = ((tile.tint >> 16 & 255) + (tile.tint >> 8 & 255) + (tile.tint & 255)) / 765f;
            float fade = Mth.lerp(tile.gloss, Math.min(0.2f * (float) Math.exp(-high / FADE), 0.05f) * strength, 0.65f * Math.max(strength, 0.5f) * (1 - 0.5f * pale));
            int alpha = (int) (Math.min(fade, 1) * (color >>> 24));
            if (alpha < 3) {
                continue;
            }
            float blur = Mth.lerp(tile.gloss, Math.min(1.7f + high / pixel * 0.09f, 5), 0.85f);
            // 字相对地面翻到下面去，从眼睛穿过地面上一点直着看过去，看到的就是倒影
            Vector3f from = new Vector3f(corner.x, 2 * ground - corner.y, corner.z);
            Vector3f across = new Vector3f(right.x, -right.y, right.z);
            Vector3f along = new Vector3f(down.x, -down.y, down.z);
            Vector3f normal = across.cross(along, new Vector3f()).normalize();
            float plain = normal.dot(from);
            if (plain < 0) {
                normal.negate();
                plain = -plain;
            }
            across.div(across.lengthSquared());
            along.div(along.lengthSquared());
            float startU = from.dot(across);
            float startV = from.dot(along);
            float marginU = blur * 2.5f / width;
            float marginV = blur * 2.5f / height;
            int out = 0b111111;
            for (int i = 0; i < 4; i++) {
                float x = offset.x + tile.x + (i >= 2 ? 1 : 0);
                float z = offset.z + tile.z + (i == 1 || i == 2 ? 1 : 0);
                w[i] = normal.x * x + normal.y * ground + normal.z * z;
                u[i] = plain * (x * across.x + ground * across.y + z * across.z) - startU * w[i];
                v[i] = plain * (x * along.x + ground * along.y + z * along.z) - startV * w[i];
                ahead[i] = plain - w[i];
                // 四个角都在字的同一边外面，这格就不用画
                out &= (u[i] < -marginU * w[i] ? 1 : 0) | (u[i] > (1 + marginU) * w[i] ? 2 : 0) | (v[i] < -marginV * w[i] ? 4 : 0)
                        | (v[i] > (1 + marginV) * w[i] ? 8 : 0) | (w[i] <= 0 ? 16 : 0) | (ahead[i] <= 0 ? 32 : 0);
            }
            if (out != 0) {
                continue;
            }
            for (int i = 0; i < 4; i++) {
                consumer.addVertex(offset.x + tile.x + (i >= 2 ? 1 : 0), ground + LIFT, offset.z + tile.z + (i == 1 || i == 2 ? 1 : 0))
                        .setColor(alpha << 24 | color & 0xFFFFFF)
                        .setUv(u[i], v[i])
                        .setUv1(Math.round((uv.u1 - uv.u0) * 32768), Math.round((uv.v1 - uv.v0) * 32768))
                        .setUv2(Math.round(uv.u0 * 32768), Math.round(uv.v0 * 32768))
                        .setUv3(w[i], blur)
                        .setNormal(width / 32, height / 32, tile.gloss)
                        .setLineWidth(ahead[i]);
            }
        }
    }

    private final Vector3f floorOffset = new Vector3f();

    /**
     * 每帧先说一声眼睛在哪
     */
    Vector3f look(Vec3 eye) {
        return floorOffset.set((float) (origin.getX() - eye.x), (float) (origin.getY() - eye.y), (float) (origin.getZ() - eye.z));
    }
}
