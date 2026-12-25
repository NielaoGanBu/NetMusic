package com.github.tartaricacid.netmusic.client.lyric;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 一句歌词附近的地面和方块：字照在上面的光，还有倒影。
 * 光是漫反射，照到的每个面都有；倒影只在平地上，越光滑越清楚，水和冰上能看出字来。
 * 方块放上去、挖掉以后会跟着变。
 */
final class LyricFloor {
    /**
     * 一格长的面分成几份算光
     */
    private static final int CELLS = 3;
    /**
     * 朝眼睛挪近这么一点，不和方块本身抢。朝眼睛挪，画面上的位置不变，棱角上不会露缝
     */
    private static final float NEARER = 1 - 0.0025f;
    /**
     * 比字的底边低这么多就照不到了，从 DIM_BELOW 开始变淡。离地最高能调到 5 格
     */
    private static final int BELOW = 7;
    private static final float DIM_BELOW = 5.2f;
    private static final int ABOVE = 4;
    private static final float DIM_ABOVE = 2;
    private static final int MAX_RADIUS = 9;
    /**
     * 背着光的面也有一点亮，不然方块一面亮一面全黑，边上像刀切的
     */
    private static final float AMBIENT = 0.3f;
    /**
     * 字离得高时，粗糙地面上的倒影每过这么多格只剩三分之一；离得低时有上限，不会越低越亮
     */
    private static final float FADE = 1.1f;
    /**
     * 地面最多被照亮到几成，很多字挤在一起也不会更亮
     */
    private static final float BRIGHTEST = 0.3f;
    /**
     * 比这还暗就看不出来，不画
     */
    private static final float DARKEST = 0.003f;
    private static final float[] NONE = new float[0];
    private static final long FRAME_NANOS = 1_500_000;
    private static final Direction[] DIRECTIONS = Direction.values();

    /**
     * 能照出倒影的一格平地
     *
     * @param gloss 有多光滑，0 是泥土，1 是水面
     * @param tint  地面本身的颜色
     */
    private record Tile(int x, int z, float top, float gloss, int tint) {
    }

    /**
     * 方块上的一个面
     */
    private static final class Face {
        private final Vector3f[] corners;
        private final Vector3f normal;
        /**
         * 这一边贴着别的方块时看不见；空的是方块里面的面，总看得见
         */
        private final @Nullable Direction side;
        private final int wide;
        private final int high;
        private float gloss;
        private int tint;
        /**
         * 第几个点被第几个字照得多亮。用到时才算，周围的方块变了也不用重算
         */
        private float @Nullable [] weights;
        /**
         * 每个点在哪，三个数一组
         */
        private float[] points = new float[0];
        /**
         * 所有字都亮着时，最亮的一点有多亮
         */
        private float peak;

        private Face(Vector3f[] corners, Vector3f normal, @Nullable Direction side) {
            this.corners = corners;
            this.normal = normal;
            this.side = side;
            wide = parts(corners[0].distance(corners[1]));
            high = parts(corners[1].distance(corners[2]));
        }

        private static int parts(float length) {
            return Math.clamp((int) Math.ceil(length * CELLS - 0.01f), 1, CELLS * 2);
        }

        private Vector3f point(int i, int j) {
            float s = i / (float) wide;
            float t = j / (float) high;
            Vector3f near = new Vector3f(corners[0]).lerp(corners[1], s);
            return near.lerp(new Vector3f(corners[3]).lerp(corners[2], s), t);
        }
    }

    private record Cell(BlockState state, List<Face> faces) {
    }

    private final ClientLevel level;
    private final Vec3 at;
    private final Vec3 toward;
    /**
     * 每个字相对 origin 在哪，三个数一组
     */
    private final float[] lights;
    private final int glyphs;
    private final float size;
    private final int radius;
    private final int startX;
    private final int startZ;
    private final int width;
    /**
     * 上次看到的方块，和现在的比一比就知道有没有变
     */
    private final BlockState[] states;
    private final Map<Integer, Cell> cells = new HashMap<>();
    private final List<Face> faces = new ArrayList<>();
    private final List<Tile> tiles = new ArrayList<>();
    /**
     * 前多少个面已经算过亮度
     */
    private int weighed;
    private long checked;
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
        this.level = level;
        this.at = at;
        this.toward = toward;
        this.size = size;
        origin = BlockPos.containing(at);
        glyphs = lights.size();
        this.lights = new float[glyphs * 3];
        for (int i = 0; i < glyphs; i++) {
            Vec3 light = lights.get(i);
            this.lights[i * 3] = (float) (light.x - origin.getX());
            this.lights[i * 3 + 1] = (float) (light.y - origin.getY());
            this.lights[i * 3 + 2] = (float) (light.z - origin.getZ());
        }
        radius = Math.min(Mth.ceil(half) + 3, MAX_RADIUS);
        // 倒影在字和人之间，往人那边多算一点。照到的是个圆，四边都要包住
        startX = Mth.floor(at.x + toward.x * 2 - radius) - origin.getX();
        startZ = Mth.floor(at.z + toward.z * 2 - radius) - origin.getZ();
        width = radius * 2 + 2;
        states = new BlockState[width * width * (BELOW + ABOVE + 2)];
        checked = level.getGameTime();
        look();
        build();
    }

    private int index(int x, int y, int z) {
        int column = x - startX;
        int row = z - startZ;
        int layer = y + BELOW + 1;
        return column < 0 || column >= width || row < 0 || row >= width || layer < 0 || layer >= BELOW + ABOVE + 2 ? -1
                : (layer * width + row) * width + column;
    }

    private BlockPos.MutableBlockPos place(BlockPos.MutableBlockPos pos, int index) {
        return pos.setWithOffset(origin, startX + index % width, index / (width * width) - BELOW - 1, startZ + index / width % width);
    }

    /**
     * @return 方块和上次看到的不一样
     */
    private boolean look() {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean changed = false;
        for (int i = 0; i < states.length; i++) {
            BlockState state = level.getBlockState(place(pos, i));
            if (states[i] != state) {
                states[i] = state;
                changed = true;
            }
        }
        return changed;
    }

    /**
     * 每帧都可以叫，一刻只看一次
     */
    void update() {
        long now = level.getGameTime();
        if (now != checked) {
            checked = now;
            if (look()) {
                build();
            }
        }
        weigh(FRAME_NANOS);
    }

    /**
     * 地形很碎时面很多，分几帧算完，免得换一句顿一下。字刚出来时还不亮，看不出是分几次补上的
     */
    private void weigh(long nanos) {
        long start = System.nanoTime();
        while (weighed < faces.size() && System.nanoTime() - start < nanos) {
            Face face = faces.get(weighed++);
            if (face.weights == null) {
                weigh(face);
            }
        }
    }

    /**
     * 从字那里往外找空着的地方，挨着这些地方的面才照得到。地底下的洞不算
     */
    private void build() {
        faces.clear();
        weighed = 0;
        tiles.clear();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        VoxelShape[] shapes = new VoxelShape[states.length];
        boolean[] open = new boolean[states.length];
        // 空着的地方，和挨着它们的方块
        boolean[] near = new boolean[states.length];
        int[] queue = new int[states.length];
        int end = 0;
        for (int glyph = 0; glyph < glyphs; glyph++) {
            int i = index(Mth.floor(lights[glyph * 3]), Mth.floor(lights[glyph * 3 + 1]), Mth.floor(lights[glyph * 3 + 2]));
            if (i >= 0 && !open[i] && !Block.isShapeFullBlock(shape(shapes, i, pos)) && !wet(i, shapes)) {
                open[i] = true;
                queue[end++] = i;
            }
        }
        for (int next = 0; next < end; next++) {
            int i = queue[next];
            near[i] = true;
            for (Direction direction : DIRECTIONS) {
                int j = beside(i, direction);
                if (j < 0 || open[j]) {
                    continue;
                }
                near[j] = true;
                VoxelShape shape = shape(shapes, j, pos);
                if (!wet(j, shapes) && !(shapes[i] != Shapes.empty() && Block.isFaceFull(shapes[i], direction)) && !(shape != Shapes.empty() && Block.isFaceFull(shape, direction.getOpposite()))) {
                    open[j] = true;
                    queue[end++] = j;
                }
            }
        }
        for (int i = 0; i < states.length; i++) {
            if (!near[i]) {
                continue;
            }
            boolean wet = wet(i, shapes);
            if (shapes[i].isEmpty() && !wet || states[i].is(Blocks.BARRIER)) {
                continue;
            }
            Cell cell = cells.get(i);
            if (cell == null || cell.state != states[i] || wet) {
                cell = new Cell(states[i], faces(i, shapes[i], wet));
                cells.put(i, cell);
            }
            for (Face face : cell.faces) {
                int j = face.side == null ? i : beside(i, face.side);
                // open 的地方一定看过形状
                if (j >= 0 && open[j] && (face.side == null || !Block.isFaceFull(shapes[j], face.side.getOpposite()))) {
                    faces.add(face);
                }
            }
            int above = beside(i, Direction.UP);
            if (wet ? above >= 0 && open[above] : LyricGround.flat(shapes[i]) && (Block.isFaceFull(shapes[i], Direction.UP) ? above >= 0 && open[above] : open[i])) {
                place(pos, i);
                float top = pos.getY() - origin.getY() + (wet ? states[i].getFluidState().getHeight(level, pos) : (float) shapes[i].max(Direction.Axis.Y));
                tiles.add(new Tile(pos.getX() - origin.getX(), pos.getZ() - origin.getZ(), top, wet ? 1 : gloss(states[i]), states[i].getMapColor(level, pos).col));
            }
        }
    }

    private int beside(int index, Direction direction) {
        return index(startX + index % width + direction.getStepX(), index / (width * width) - BELOW - 1 + direction.getStepY(),
                startZ + index / width % width + direction.getStepZ());
    }

    private boolean wet(int index, VoxelShape[] shapes) {
        return shapes[index].isEmpty() && !states[index].getFluidState().isEmpty();
    }

    private VoxelShape shape(VoxelShape[] shapes, int index, BlockPos.MutableBlockPos pos) {
        VoxelShape shape = shapes[index];
        if (shape == null) {
            BlockState state = states[index];
            if (state.isAir()) {
                shape = Shapes.empty();
            } else {
                shape = state.getCollisionShape(level, place(pos, index));
                if (shape.isEmpty()) {
                    // 一层雪没有碰撞，但看得见
                    shape = state.getVisualShape(level, pos, CollisionContext.empty());
                }
            }
            shapes[index] = shape;
        }
        return shape;
    }

    /**
     * 照着方块的模型来，台阶、栅栏这些才对得上。箱子这种不是普通模型的，照着外形来
     */
    private List<Face> faces(int index, VoxelShape shape, boolean wet) {
        BlockState state = states[index];
        BlockPos pos = place(new BlockPos.MutableBlockPos(), index).immutable();
        Vector3f base = new Vector3f(pos.getX() - origin.getX(), pos.getY() - origin.getY(), pos.getZ() - origin.getZ());
        List<Face> found = new ArrayList<>();
        if (wet) {
            float top = state.getFluidState().getHeight(level, pos);
            box(found, base, new AABB(0, 0, 0, 1, top, 1), Direction.UP, Direction.UP);
        } else {
            boolean full = Block.isShapeFullBlock(shape);
            if (state.getRenderShape() == RenderShape.MODEL) {
                Vec3 offset = state.getOffset(pos);
                Vector3f from = new Vector3f(base).add((float) offset.x, (float) offset.y, (float) offset.z);
                List<BlockStateModelPart> parts = new ArrayList<>();
                Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state).collectParts(RandomSource.create(state.getSeed(pos)), parts);
                for (BlockStateModelPart part : parts) {
                    for (Direction side : DIRECTIONS) {
                        model(found, part.getQuads(side), from, side, full);
                    }
                    model(found, part.getQuads(null), from, null, full);
                }
            }
            if (found.isEmpty() && state.getRenderShape() != RenderShape.MODEL) {
                VoxelShape outline = state.getShape(level, pos);
                for (AABB box : (outline.isEmpty() ? shape : outline).toAabbs()) {
                    for (Direction direction : DIRECTIONS) {
                        box(found, base, box, direction, edge(box, direction) ? direction : null);
                    }
                }
            }
        }
        float gloss = wet ? 1 : gloss(state);
        int tint = state.getMapColor(level, pos).col;
        for (Face face : found) {
            face.gloss = gloss;
            face.tint = tint;
        }
        return found;
    }

    private static void model(List<Face> found, List<BakedQuad> quads, Vector3f from, @Nullable Direction side, boolean full) {
        for (BakedQuad quad : quads) {
            // 贴图上有洞的，整块的（玻璃、树叶）照着画，别的会在空的地方亮起来
            if (!full && quad.materialInfo().layer() != ChunkSectionLayer.SOLID) {
                continue;
            }
            Vector3f[] corners = new Vector3f[4];
            for (int i = 0; i < 4; i++) {
                corners[i] = new Vector3f(quad.position(i)).add(from);
            }
            add(found, corners, side);
        }
    }

    private static boolean edge(AABB box, Direction direction) {
        double value = direction.getAxisDirection() == Direction.AxisDirection.POSITIVE ? box.max(direction.getAxis()) : 1 - box.min(direction.getAxis());
        return value >= 1;
    }

    private static void box(List<Face> found, Vector3f base, AABB box, Direction direction, @Nullable Direction side) {
        Direction.Axis axis = direction.getAxis();
        boolean positive = direction.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        Direction.Axis first = axis == Direction.Axis.X ? Direction.Axis.Y : axis == Direction.Axis.Y ? Direction.Axis.Z : Direction.Axis.X;
        Direction.Axis second = axis == Direction.Axis.X ? Direction.Axis.Z : axis == Direction.Axis.Y ? Direction.Axis.X : Direction.Axis.Y;
        Vector3f[] corners = new Vector3f[4];
        for (int i = 0; i < 4; i++) {
            // 朝外看是逆时针，算出来的朝向才对
            int turn = positive ? i : 3 - i;
            Vector3f corner = new Vector3f();
            corner.setComponent(axis.ordinal(), (float) (positive ? box.max(axis) : box.min(axis)));
            corner.setComponent(first.ordinal(), (float) (turn == 1 || turn == 2 ? box.max(first) : box.min(first)));
            corner.setComponent(second.ordinal(), (float) (turn >= 2 ? box.max(second) : box.min(second)));
            corners[i] = corner.add(base);
        }
        add(found, corners, side);
    }

    private static void add(List<Face> found, Vector3f[] corners, @Nullable Direction side) {
        Vector3f normal = new Vector3f(corners[2]).sub(corners[0]).cross(new Vector3f(corners[3]).sub(corners[1]));
        if (normal.lengthSquared() < 1e-10f) {
            return;
        }
        normal.normalize();
        Vector3f middle = new Vector3f(corners[0]).add(corners[2]);
        for (Face other : found) {
            // 草方块的侧面是两层叠着的，只算一层
            if (other.normal.dot(normal) > 0.99f && new Vector3f(other.corners[0]).add(other.corners[2]).distanceSquared(middle) < 1e-6f) {
                return;
            }
        }
        found.add(new Face(corners, normal, side));
    }

    /**
     * 算一个面上每个点被每个字照得多亮
     */
    private void weigh(Face face) {
        int count = (face.wide + 1) * (face.high + 1);
        float[] weights = new float[count * glyphs];
        float[] points = new float[count * 3];
        boolean ground = face.normal.y > 0.99f;
        float centerX = (float) (at.x - origin.getX() + toward.x * 2);
        float centerZ = (float) (at.z - origin.getZ() + toward.z * 2);
        float bottom = (float) (at.y - origin.getY());
        float nx = face.normal.x;
        float ny = face.normal.y;
        float nz = face.normal.z;
        int next = 0;
        int put = 0;
        for (int j = 0; j <= face.high; j++) {
            for (int i = 0; i <= face.wide; i++) {
                Vector3f point = face.point(i, j);
                float x = points[put++] = point.x;
                float y = points[put++] = point.y;
                float z = points[put++] = point.z;
                float outward = ((x - centerX) * (x - centerX) + (z - centerZ) * (z - centerZ)) / (radius * radius);
                // 只算到这么远，到边上要淡没，不然地上有一条线
                float edge = Mth.square(Math.max(1 - outward, 0)) * fade(bottom - y, DIM_BELOW, BELOW) * fade(y - bottom, DIM_ABOVE, ABOVE);
                if (edge <= 0) {
                    next += glyphs;
                    continue;
                }
                float sum = 0;
                for (int light = 0; light < lights.length; light += 3) {
                    float dx = lights[light] - x;
                    float dy = lights[light + 1] - y;
                    float dz = lights[light + 2] - z;
                    boolean above = ground && dy > 0;
                    if (above) {
                        dy += 0.1f;
                    }
                    // 字是一片光，不是一个点：离地比字的大小还近时，不会越近越亮
                    float squared = dx * dx + dy * dy + dz * dz + size * size;
                    float facing = Math.max((dx * nx + dy * ny + dz * nz) / (float) Math.sqrt(squared), 0);
                    if (!above) {
                        facing += AMBIENT * (1 - facing);
                    }
                    float weight = edge * facing / squared;
                    weights[next++] = weight;
                    sum += weight;
                }
                face.peak = Math.max(face.peak, sum);
            }
        }
        face.points = points;
        // 一点都照不到的不用留着
        face.weights = face.peak > 0 ? weights : NONE;
    }

    private static float fade(float away, float from, float to) {
        float left = Math.clamp((to - away) / (to - from), 0, 1);
        return left * left * (3 - 2 * left);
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
     * @param shine  每个字现在多亮
     */
    void pool(VertexConsumer consumer, Vector3f offset, float[] shine, int color) {
        float brightest = 0;
        for (float light : shine) {
            brightest = Math.max(brightest, light);
        }
        int[] shade = new int[(CELLS * 2 + 1) * (CELLS * 2 + 1)];
        for (Face face : faces) {
            float[] weights = face.weights;
            // 背对眼睛的面不画，不然会从方块边上漏出一条亮线
            if (weights == null || face.peak * brightest < DARKEST || face.normal.x * (face.points[0] + offset.x) + face.normal.y * (face.points[1] + offset.y)
                    + face.normal.z * (face.points[2] + offset.z) >= 0) {
                continue;
            }
            int across = face.wide + 1;
            int next = 0;
            float most = 0;
            for (int i = 0; i < across * (face.high + 1); i++) {
                float light = 0;
                for (int glyph = 0; glyph < glyphs; glyph++) {
                    light += weights[next++] * shine[glyph];
                }
                most = Math.max(most, light);
                // 光滑的地面主要是倒影，漫反射少一些
                light *= 1 - face.gloss * 0.6f;
                shade[i] = 0xFF000000 | lit(light, color >> 16 & 255, face.tint >> 16 & 255) << 16 | lit(light, color >> 8 & 255, face.tint >> 8 & 255) << 8 | lit(light, color & 255, face.tint & 255);
            }
            if (most < DARKEST) {
                continue;
            }
            for (int j = 0; j < face.high; j++) {
                for (int i = 0; i < face.wide; i++) {
                    int corner = j * across + i;
                    point(consumer, offset, face.points, corner, shade);
                    point(consumer, offset, face.points, corner + 1, shade);
                    point(consumer, offset, face.points, corner + across + 1, shade);
                    point(consumer, offset, face.points, corner + across, shade);
                }
            }
        }
    }

    private static void point(VertexConsumer consumer, Vector3f offset, float[] points, int index, int[] shade) {
        consumer.addVertex((points[index * 3] + offset.x) * NEARER, (points[index * 3 + 1] + offset.y) * NEARER, (points[index * 3 + 2] + offset.z) * NEARER).setColor(shade[index]);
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
                consumer.addVertex((offset.x + tile.x + (i >= 2 ? 1 : 0)) * NEARER, ground * NEARER, (offset.z + tile.z + (i == 1 || i == 2 ? 1 : 0)) * NEARER)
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
