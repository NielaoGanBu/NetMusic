package com.github.tartaricacid.netmusic.client.lyric;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 在玩家看得见的附近选地面上的一格，歌词悬在它上方。只负责选位置和看位置还能不能用
 */
final class LyricGround {
    private static final int DEPTH = 9;
    /**
     * 这句出完时人会走出这么多格，才算在走
     */
    private static final float MOVING = 1;
    /**
     * 走动时要多试几种远近，每种只看最好的这么多格，免得卡一下
     */
    private static final int MOVING_TRIES = 60;
    /**
     * 平视时最近放多近；低头看时可以近一些
     */
    private static final float NEAREST = 3;
    private static final float NEAREST_DOWN = 1.8f;
    /**
     * 整句比画面边缘还出去这么多度，就等于看不见
     */
    private static final double MAX_HIDDEN = 4;
    /**
     * 地方不够大时，字缩到几成再找
     */
    private static final float[] SHRINK = {1, 0.7f, 0.45f};
    /**
     * 走到头的那里放不下时，只往前算几成
     */
    private static final float[] LEADS = {1, 0.5f, 0.2f};
    /**
     * 往前算得越远，走到时也留得越远，字才不会忽大忽小
     */
    static final float LEAD_MORE = 0.4f;
    /**
     * 上面不够高，或者低头看的时候，离地的高度降到几成
     */
    private static final float[] LOWER = {1, 0.5f, 0};
    private static final float YAW_STEP = 7;
    /**
     * 离地最少这么多格，免得和地面的花纹叠在一起闪
     */
    private static final float TOUCHING = 0.03f;
    /**
     * 站到侧面，和字面差了这么多度，就认不出字了
     */
    private static final double TOO_ASKEW = 60;

    /**
     * 玩家现在怎么看，想要什么样的位置
     *
     * @param aim      最想放在哪个方向
     * @param distance 最想放多远
     * @param gap      离地多高（格）
     */
    record Wish(float viewYaw, float viewPitch, float halfViewX, float halfViewY, float aim, float distance, float gap) {
    }

    /**
     * 一句歌词有多大。都是离眼睛 1 格远时的，乘上距离才是格数
     */
    record Size(float halfWidth, float height) {
    }

    /**
     * 选中的那一格。选好以后，后面的歌词都放在这里，直到看不见
     *
     * @param base     地面那一格顶面的正中；悬在半空时是字的底边中点
     * @param distance 选的时候离眼睛多远，字的大小按它定，之后不变
     * @param lean     往后仰多少度。只有悬在半空时才不是 0
     * @param plant    这一格的花草有多高，字要放在花草上面
     * @param grounded 下面有没有地面
     */
    record Spot(Vec3 base, float distance, float yaw, float lean, float plant, boolean grounded) {
    }

    /**
     * 一句歌词在选中的那一格上方怎么放
     *
     * @param gap    离地多高
     * @param shrink 地方小，缩到几成
     */
    record Fit(Spot spot, float gap, float shrink) {
        Vec3 bottom() {
            return spot.base.add(0, gap, 0);
        }
    }

    private record Column(double top, float plant, boolean fluid) {
    }

    private record Candidate(Spot spot, double cost) {
    }

    private static final Column NOTHING = new Column(Double.NaN, 0, false);

    private final ClientLevel level;
    private final Entity viewer;
    private final Vec3 eye;
    private final Wish wish;
    private final Size size;
    private final Map<Long, Column> columns = new HashMap<>();

    private LyricGround(ClientLevel level, Entity viewer, Vec3 eye, Wish wish, Size size) {
        this.level = level;
        this.viewer = viewer;
        this.eye = eye;
        this.wish = wish;
        this.size = size;
    }

    /**
     * @param lead 玩家在走动时，这句出完大约会往前走多远。那里没地方，就放近一些
     * @return 附近没有能放的地方时为空
     */
    static @Nullable Fit find(ClientLevel level, Entity viewer, Vec3 eye, Vec3 lead, Wish wish, Size size) {
        LyricGround search = new LyricGround(level, viewer, eye, wish, size);
        boolean moving = lead.length() > MOVING;
        for (float shrink : SHRINK) {
            for (float part : LEADS) {
                for (float lower : LOWER) {
                    float gap = Math.max(wish.gap * lower, TOUCHING);
                    List<Candidate> candidates = search.candidates(lead.scale(part), gap, shrink);
                    for (Candidate candidate : moving ? candidates.subList(0, Math.min(candidates.size(), MOVING_TRIES)) : candidates) {
                        Fit fit = new Fit(candidate.spot, Math.max(gap, candidate.spot.plant), shrink);
                        if (search.open(fit) && search.seen(fit) == 5) {
                            return fit;
                        }
                    }
                }
                if (!moving) {
                    break;
                }
            }
        }
        return null;
    }

    /**
     * 上一句的位置还看得见，就接着用
     *
     * @param lead 这句出完时人会往前走多远。到时候会穿过去或者甩在后面的，就不用了
     * @return 走远了、转头看不见了、被挡住了，或者新的一句放不下时为空
     */
    static @Nullable Fit stay(ClientLevel level, Entity viewer, Vec3 eye, Vec3 lead, Wish wish, Size size, Spot spot) {
        LyricGround search = new LyricGround(level, viewer, eye, wish, size);
        boolean moving = lead.length() > MOVING;
        if (!moving && spot.distance > wish.distance * 1.8f) {
            // 跑的时候放得又远又大，停下来就换个近的
            return null;
        }
        double away = Math.hypot(spot.base.x - eye.x, spot.base.z - eye.z);
        if (spot.grounded && away > 0.1) {
            float toward = yawTo(eye, spot.base);
            if (Math.abs(Mth.wrapDegrees(toward - spot.yaw)) > TOO_ASKEW) {
                // 人绕到了侧面或背后。位置不变，新的一句转过来正对着人
                spot = new Spot(spot.base, spot.distance, toward, 0, spot.plant, true);
            }
        }
        for (float shrink : SHRINK) {
            for (float lower : spot.grounded ? LOWER : new float[]{0}) {
                Fit fit = new Fit(spot, spot.grounded ? Math.max(wish.gap * lower, Math.max(spot.plant, TOUCHING)) : 0, shrink);
                Vec3 middle = search.middle(fit);
                double far = middle.distanceTo(eye);
                if (far < spot.distance * 0.4 || far > spot.distance * 2.2 + 2 || !search.inView(fit, middle)) {
                    continue;
                }
                if (moving && (middle.distanceTo(eye.add(lead)) < spot.distance * shrink * 0.5 || !search.ahead(fit, middle, eye.add(lead)))) {
                    continue;
                }
                if (search.open(fit) && search.seen(fit) >= 3) {
                    return fit;
                }
            }
        }
        return null;
    }

    /**
     * 字的大小按多远来定：现在和走过去之后的中间，偏向现在，不然刚出来时太小
     */
    static double between(double now, double later) {
        return Math.pow(now, 0.6) * Math.pow(later, 0.4);
    }

    private static float yawTo(Vec3 from, Vec3 to) {
        return (float) Math.toDegrees(Math.atan2(from.x - to.x, to.z - from.z));
    }

    /**
     * 整句往后仰时，从底边到顶边的方向
     */
    static Vec3 up(float yaw, float lean) {
        Vec3 away = Vec3.directionFromRotation(0, yaw);
        double radians = Math.toRadians(lean);
        return new Vec3(away.x * Math.sin(radians), Math.cos(radians), away.z * Math.sin(radians));
    }

    private Vec3 middle(Fit fit) {
        return fit.bottom().add(up(fit.spot.yaw, fit.spot.lean).scale(size.height * fit.spot.distance * fit.shrink / 2));
    }

    /**
     * 中间在画面里，而且露出来大半句
     */
    private boolean inView(Fit fit, Vec3 middle) {
        double far = Math.max(middle.distanceTo(eye), 0.1);
        double half = Math.toDegrees(Math.atan(size.halfWidth * fit.spot.distance * fit.shrink / far));
        double tall = Math.toDegrees(Math.atan(size.height * fit.spot.distance * fit.shrink / 2 / far));
        double side = Math.abs(Mth.wrapDegrees(yawTo(eye, middle) - wish.viewYaw));
        return side + half * 0.4 < wish.halfViewX && Math.abs(pitchTo(middle) - wish.viewPitch) + tall * 0.6 < wish.halfViewY;
    }

    /**
     * 人走到 later 时，还在画面左右范围里
     */
    private boolean ahead(Fit fit, Vec3 middle, Vec3 later) {
        double half = Math.toDegrees(Math.atan(size.halfWidth * fit.spot.distance * fit.shrink / Math.max(middle.distanceTo(later), 0.1)));
        return Math.abs(Mth.wrapDegrees(yawTo(later, middle) - wish.viewYaw)) + half * 0.4 < wish.halfViewX;
    }

    private double pitchTo(Vec3 at) {
        return Math.toDegrees(Math.atan2(eye.y - at.y, Math.hypot(at.x - eye.x, at.z - eye.z)));
    }

    private List<Candidate> candidates(Vec3 lead, float gap, float shrink) {
        Map<Long, Candidate> found = new HashMap<>();
        float room = Math.max(wish.halfViewX - (float) Math.toDegrees(Math.atan(size.halfWidth * shrink)) - 2, 0);
        float aim = Math.clamp(Mth.wrapDegrees(wish.aim - wish.viewYaw), -room, room);
        float nearest = Mth.lerp(Math.clamp((wish.viewPitch - 15) / 25, 0, 1), NEAREST, NEAREST_DOWN);
        int steps = (int) (room / YAW_STEP);
        for (int i = -steps - 1; i <= steps; i++) {
            Vec3 way = Vec3.directionFromRotation(0, wish.viewYaw + (i < -steps ? aim : i * YAW_STEP));
            for (float far = nearest; far <= wish.distance * 1.5f + 1 + lead.length() * LEAD_MORE; far += 0.7f) {
                int x = Mth.floor(eye.x + way.x * far + lead.x);
                int z = Mth.floor(eye.z + way.z * far + lead.z);
                long key = BlockPos.asLong(x, 0, z);
                if (!found.containsKey(key)) {
                    Candidate candidate = candidate(x, z, lead, gap, shrink, aim, room, nearest);
                    if (candidate != null) {
                        found.put(key, candidate);
                    }
                }
            }
        }
        List<Candidate> sorted = new ArrayList<>(found.values());
        sorted.sort(Comparator.comparingDouble(Candidate::cost));
        return sorted;
    }

    private @Nullable Candidate candidate(int x, int z, Vec3 lead, float gap, float shrink, float aim, float room, float nearest) {
        Column column = column(x, z);
        if (Double.isNaN(column.top)) {
            return null;
        }
        gap = Math.max(gap, column.plant);
        Vec3 base = new Vec3(x + 0.5, column.top, z + 0.5);
        double away = Math.hypot(base.x - eye.x, base.z - eye.z);
        float yaw = yawTo(eye, base);
        double side = Mth.wrapDegrees(yaw - wish.viewYaw);
        if (away < nearest * 0.8 || Math.abs(side) > room + 1) {
            return null;
        }
        // 走动时按走过去之后的远近来定大小
        double later = Math.hypot(base.x - eye.x - lead.x, base.z - eye.z - lead.z);
        float distance = (float) Math.hypot(between(away, later), eye.y - column.top - gap);
        if (later < distance * shrink * 0.5) {
            return null;
        }
        Spot spot = new Spot(base, distance, yaw, 0, column.plant, true);
        Vec3 middle = middle(new Fit(spot, gap, shrink));
        double edge = wish.halfViewY - Math.toDegrees(Math.atan(size.height * shrink / 2)) - 3;
        double off = Math.abs(pitchTo(middle) - wish.viewPitch);
        double hidden = Math.max(off - Math.max(edge, 0), 0);
        if (hidden > MAX_HIDDEN) {
            return null;
        }
        double cost = Math.abs(side - aim) / 6 + Math.abs(later - wish.distance - lead.length() * LEAD_MORE) / 2 + hidden * 0.5 + off / 40 + (column.fluid ? 1 : 0);
        // 下面一片平整的更好看，不平也能用
        double radians = Math.toRadians(yaw);
        double half = size.halfWidth * distance * shrink;
        for (int i = -2; i <= 2; i++) {
            double near = column(Mth.floor(base.x + Math.cos(radians) * half * i / 2), Mth.floor(base.z + Math.sin(radians) * half * i / 2)).top;
            cost += Double.isNaN(near) || Math.abs(near - column.top) > 0.07 ? 0.4 : 0;
        }
        return new Candidate(spot, cost);
    }

    /**
     * 整句占的地方有没有方块。花草不算
     */
    private boolean open(Fit fit) {
        double half = size.halfWidth * fit.spot.distance * fit.shrink + 0.1;
        double height = size.height * fit.spot.distance * fit.shrink;
        Vec3 bottom = fit.bottom();
        Vec3 up = up(fit.spot.yaw, fit.spot.lean);
        double radians = Math.toRadians(fit.spot.yaw);
        int wide = Math.max(Mth.ceil(half * 2 / 0.4), 1);
        int tall = Math.max(Mth.ceil(height / 0.4), 1);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i <= wide; i++) {
            double along = half * (i * 2.0 / wide - 1);
            for (int j = 0; j <= tall; j++) {
                Vec3 at = bottom.add(up.scale(height * j / tall)).add(Math.cos(radians) * along, 0, Math.sin(radians) * along);
                pos.set(Mth.floor(at.x), Mth.floor(at.y), Mth.floor(at.z));
                VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
                if (!shape.isEmpty() && shape.bounds().move(pos).contains(at)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * @return 中间和四个角附近，五个点里有几个没被挡住
     */
    private int seen(Fit fit) {
        double half = size.halfWidth * fit.spot.distance * fit.shrink * 0.9;
        double radians = Math.toRadians(fit.spot.yaw);
        Vec3 end = new Vec3(Math.cos(radians) * half, 0, Math.sin(radians) * half);
        Vec3 up = up(fit.spot.yaw, fit.spot.lean).scale(size.height * fit.spot.distance * fit.shrink * 0.4);
        Vec3 middle = middle(fit);
        int seen = 0;
        for (Vec3 point : List.of(middle, middle.add(end).add(up), middle.add(end).subtract(up), middle.subtract(end).add(up), middle.subtract(end).subtract(up))) {
            seen += blocked(level, viewer, eye, point) ? 0 : 1;
        }
        return seen;
    }

    private static boolean blocked(ClientLevel level, Entity viewer, Vec3 eye, Vec3 point) {
        Vec3 from = sight(level, viewer, eye, point);
        return from == null || clip(level, viewer, from, point).getType() != HitResult.Type.MISS;
    }

    /**
     * 旁观者可以钻进方块里。游戏不画方块的里面，所以一直到穿出去为止都不挡视线
     *
     * @return 视线从哪里开始会被挡住。到终点都还在方块里时为空
     */
    private static @Nullable Vec3 sight(ClientLevel level, Entity viewer, Vec3 from, Vec3 to) {
        Vec3 way = to.subtract(from);
        int steps = Math.max((int) Math.ceil(way.length() / 0.2), 1);
        for (int i = 0; i <= steps; i++) {
            Vec3 at = from.add(way.scale(i / (double) steps));
            if (!inside(level, viewer, at)) {
                return at;
            }
        }
        return null;
    }

    static boolean inside(ClientLevel level, Entity viewer, Vec3 at) {
        BlockPos pos = BlockPos.containing(at);
        VoxelShape shape = level.getBlockState(pos).getVisualShape(level, pos, CollisionContext.of(viewer));
        return !shape.isEmpty() && shape.bounds().move(pos).contains(at);
    }

    private static HitResult clip(ClientLevel level, Entity viewer, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, viewer));
    }

    /**
     * @return 朝一个方向最多看到多远，超过 to 就算到 to。四周全是方块时也算看得到
     */
    static double reach(ClientLevel level, Entity viewer, Vec3 eye, Vec3 to) {
        Vec3 from = sight(level, viewer, eye, to);
        if (from == null) {
            return eye.distanceTo(to);
        }
        return clip(level, viewer, from, to).getLocation().distanceTo(eye);
    }

    /**
     * @return 离地 gap 格的字挪到这里时，底边该在多高。没有地面时是 NaN
     */
    static double bottom(ClientLevel level, Entity viewer, Vec3 eye, Vec3 at, float gap) {
        Column column = new LyricGround(level, viewer, eye, null, null).scan(Mth.floor(at.x), Mth.floor(at.z));
        return column.top + Math.max(gap, column.plant);
    }

    private Column column(int x, int z) {
        return columns.computeIfAbsent(BlockPos.asLong(x, 0, z), key -> scan(x, z));
    }

    /**
     * 从比眼睛高一点的地方往下找第一块地面，水面也算。头顶是天花板就先穿过去
     */
    private Column scan(int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int level0 = Mth.floor(eye.y);
        boolean open = false;
        int plants = 0;
        for (int y = Mth.floor(eye.y + 1.2); y >= level0 - DEPTH; y--) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            VoxelShape shape = state.getCollisionShape(level, pos);
            if (shape.isEmpty()) {
                FluidState fluid = state.getFluidState();
                if (fluid.isEmpty()) {
                    open = true;
                    plants = state.isAir() ? 0 : plants + 1;
                } else if (open) {
                    return new Column(y + fluid.getHeight(level, pos), plants, true);
                }
            } else if (open) {
                return new Column(y + shape.max(Direction.Axis.Y), plants, false);
            } else if (y <= level0) {
                return NOTHING;
            }
        }
        return NOTHING;
    }

    /**
     * 整块的顶面，或者半砖、雪、地毯这种铺满一格的
     */
    static boolean flat(VoxelShape shape) {
        if (Block.isFaceFull(shape, Direction.UP)) {
            return true;
        }
        List<AABB> boxes = shape.toAabbs();
        if (boxes.size() != 1) {
            return false;
        }
        AABB box = boxes.getFirst();
        return box.maxY <= 1 && box.minX <= 0 && box.minZ <= 0 && box.maxX >= 1 && box.maxZ >= 1;
    }
}
