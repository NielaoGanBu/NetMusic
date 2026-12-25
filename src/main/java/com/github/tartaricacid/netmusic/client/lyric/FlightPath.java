package com.github.tartaricacid.netmusic.client.lyric;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 猜用鞘翅飞的人接下来会飞到哪。假设他一直朝现在看的方向飞，放烟花的节奏和刚才几秒一样，
 * 然后照游戏自己的滑翔规则一刻一刻往前推
 */
final class FlightPath {
    /**
     * 记住最近这么多刻里，哪几刻有烟花在推
     */
    private static final int MEMORY = 160;

    private final boolean[] rockets = new boolean[MEMORY];
    private int count;
    private int lastTick = -1;

    /**
     * 每帧叫一次，一刻只记一次。没在飞就全忘掉
     */
    void update(LivingEntity viewer) {
        if (!viewer.isFallFlying()) {
            count = 0;
            return;
        }
        if (viewer.tickCount == lastTick) {
            return;
        }
        lastTick = viewer.tickCount;
        rockets[count++ % MEMORY] = !viewer.level().getEntitiesOfClass(FireworkRocketEntity.class, viewer.getBoundingBox().inflate(8),
                rocket -> rocket.attachedToEntity == viewer).isEmpty();
    }

    /**
     * @return 从最近哪一段来猜：放过两次烟花，就是这两次隔的那么多刻；不然是记得的全部
     */
    private int rhythm() {
        int known = Math.min(count, MEMORY);
        int later = -1;
        for (int back = 1; back < known; back++) {
            if (rockets[(count - back) % MEMORY] && !rockets[(count - back - 1) % MEMORY]) {
                if (later >= 0) {
                    return back - later;
                }
                later = back;
            }
        }
        return known;
    }

    /**
     * @param from   眼睛现在在哪
     * @param motion 现在每刻走多远
     * @return 每一刻眼睛在哪，第 0 个就是现在
     */
    List<Vec3> ahead(Vec3 from, Vec3 motion, float yaw, float pitch, double gravity, int ticks) {
        Vec3 look = Vec3.directionFromRotation(pitch, yaw);
        List<Vec3> path = new ArrayList<>(ticks + 1);
        path.add(from);
        int rhythm = rhythm();
        for (int i = 0; i < ticks; i++) {
            if (rhythm > 0 && rockets[(count - rhythm + i % rhythm) % MEMORY]) {
                motion = motion.add(look.scale(0.1)).add(look.scale(1.5).subtract(motion).scale(0.5));
            }
            motion = glide(motion, look, pitch, gravity);
            from = from.add(motion);
            path.add(from);
        }
        return path;
    }

    /**
     * 原版滑翔一刻的速度变化：下落变前冲，抬头把前冲换成高度，再慢慢转向看的方向
     */
    private static Vec3 glide(Vec3 motion, Vec3 look, float pitch, double gravity) {
        double flat = look.horizontalDistance();
        double speed = motion.horizontalDistance();
        double lean = Math.toRadians(pitch);
        double lift = Mth.square(Math.cos(lean));
        motion = motion.add(0, gravity * (-1 + lift * 0.75), 0);
        if (flat > 0) {
            Vec3 way = new Vec3(look.x / flat, 0, look.z / flat);
            if (motion.y < 0) {
                double push = motion.y * -0.1 * lift;
                motion = motion.add(way.x * push, push, way.z * push);
            }
            if (lean < 0) {
                double climb = speed * -Math.sin(lean) * 0.04;
                motion = motion.add(-way.x * climb, climb * 3.2, -way.z * climb);
            }
            motion = motion.add((way.x * speed - motion.x) * 0.1, 0, (way.z * speed - motion.z) * 0.1);
        }
        return motion.multiply(0.99, 0.98, 0.99);
    }

    /**
     * @return 顺着这条路飞，第几刻之前不会撞上东西
     */
    static int clear(ClientLevel level, LivingEntity viewer, List<Vec3> path) {
        for (int i = 1; i < path.size(); i++) {
            if (hits(level, viewer, path.get(i - 1), path.get(i))) {
                return i - 1;
            }
        }
        return path.size() - 1;
    }

    static boolean hits(ClientLevel level, LivingEntity viewer, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, viewer)).getType() != HitResult.Type.MISS;
    }
}
