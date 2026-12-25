package com.github.tartaricacid.netmusic.client.lyric;

import com.github.tartaricacid.netmusic.api.lyric.LyricTimeline;
import com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 歌词一句一句浮在眼前的世界里，唱到哪个字，哪个字弹出来。
 * 灵感来自 DangoMusic 的 3D 歌词，代码是另外写的。
 */
public final class FloatingLyrics {
    /**
     * 字的大小按这个距离定。设得更近就更大，更远就更小
     */
    private static final float NORMAL_DISTANCE = 10;
    private static final float MIN_DISTANCE = 1.5f;
    /**
     * 走到歌词跟前时，它会往后退，至少留这么远（占出现时距离的比例）
     */
    private static final float KEEP_AWAY = 0.6f;
    /**
     * 离 1 格远时，一个像素有多大
     */
    private static final float PIXEL = 0.0058f;
    private static final int MAX_WIDTH = 190;
    private static final int LINE_HEIGHT = 11;
    private static final int LEAVE_MS = 420;
    private static final int LINGER_MS = 2500;
    private static final int WIGGLE_FPS = 8;
    private static final float DAY_GLOW = 0.16f;
    private static final float TRANSLATION_SCALE = 0.7f;
    /**
     * 歌词固定在世界里。转头超过这个角度，才跟过来
     */
    private static final float FOLLOW_YAW = 38;
    private static final float FOLLOW_PITCH = 26;
    /**
     * 高低调到 0 时，歌词比视线高这么多度
     */
    private static final float MIDDLE_PITCH = -9;
    /**
     * 转得比这快（度/秒），新的一句就先跟着落点走
     */
    private static final float TURNING = 40;
    /**
     * 甩头这么快时看不清字，等慢下来再出，最多等 HOLD_MS
     */
    private static final float TOO_FAST = 170;
    private static final int HOLD_MS = 260;
    /**
     * 推迟过的字，一个接一个补出来
     */
    private static final int CATCH_UP_MS = 28;
    private static final float MAX_LANDING_SECONDS = 1.2f;
    /**
     * 字面最多比视线慢多少度
     */
    private static final float MAX_TILT = 24;
    /**
     * 6DoF 的字会转，字距拉开这么多倍才不会叠在一起
     */
    private static final float SPACE_GAP = 1.28f;

    /**
     * 定在原地的歌词：一行最多多宽。太宽了很难找到那么大的空地方
     */
    private static final int GROUND_WIDTH = 130;
    /**
     * 按设置的远近放会显得太远，打个折
     */
    private static final float GROUND_DISTANCE = 0.7f;
    /**
     * 定在原地的字要大一些才压得住场面
     */
    private static final float GROUND_SIZE = 1.45f;
    /**
     * 每行字下面空着这么多像素，不算在高度里
     */
    private static final int GROUND_GAP = 2;
    private static final int GROUND_HOLD_MS = 400;
    /**
     * 厚度设成 100% 时有多少像素
     */
    private static final float THICK = 3;
    /**
     * 按这句唱完时人会走到哪来选地方，免得字还没出完人就穿过去了。最多往前算这么多格
     */
    private static final float MAX_LEAD = 26;
    /**
     * 最后一个字出来以后，再留这么久看一眼；一句至少留 MIN_READ_MS
     */
    private static final int READ_MS = 900;
    private static final int MIN_READ_MS = 1800;
    /**
     * 快到这个速度（格/秒），定在哪都会一下飞过去，歌词改成在前面带着飞。慢到 RUSH_END 才算停
     */
    private static final float RUSH = 11;
    private static final float RUSH_END = 8;
    private static final float GLIDING = 5;
    /**
     * 带着飞时离眼睛多远，从远到近慢慢靠过来（占原定距离的比例）
     */
    private static final float RIDE_FAR = 1.35f;
    private static final float RIDE_NEAR = 0.85f;
    /**
     * 带着飞时，离开视线中间这么多度就跟过来
     */
    private static final float RIDE_YAW = 9;
    private static final float RIDE_PITCH = 6;

    private static final List<Floating> SHOWN = new ArrayList<>();
    private static int session;
    private static int shownIndex = -1;
    private static long lastFrame;
    private static final ViewPredictor VIEW = new ViewPredictor();
    private static Vec3 lastEye = Vec3.ZERO;
    /**
     * 玩家每秒走多远，抹平过的
     */
    private static Vec3 velocity = Vec3.ZERO;
    /**
     * 正在用鞘翅飞，或者骑马、坐船这样跑得很快
     */
    private static boolean rushing;
    /**
     * 歌现在放到哪（毫秒）
     */
    private static long clock;
    /**
     * 光晕多亮：夜里和洞里是 1，大太阳底下要压低，不然和天空糊成一片白
     */
    private static float glow = 1;
    /**
     * 定在原地的歌词现在放在哪一格上方。只要还看得见，每一句都放在这里
     */
    private static LyricGround.@Nullable Spot anchor;
    private static @Nullable ClientLevel anchorLevel;
    private static int anchorKey;

    /**
     * 一个字：在哪、什么时候出来
     */
    private record Glyph(String text, float x, float y, int width, int atMs, FormattedCharSequence shaped) {
        Glyph(String text, float x, float y, int width, int atMs) {
            this(text, x, y, width, atMs, shape(text));
        }
    }

    private static FormattedCharSequence shape(String text) {
        return Component.literal(text).getVisualOrderText();
    }

    private static final class Floating {
        final List<Glyph> glyphs = new ArrayList<>();
        final List<Glyph> translation = new ArrayList<>();
        final int seed;
        /**
         * 离眼睛多远。被墙挡住会拉近，字跟着按比例缩小，看起来还是一样大
         */
        float distance;
        final float scalePerBlock;
        final float top;
        final float translationTop;
        final LyricEffect effect;
        /**
         * 该出现在视线偏右、偏下多少度
         */
        final float yaw;
        final float pitch;
        /**
         * 整句占的角度的一半，用来判断会不会伸到画面外
         */
        final float halfAngle;
        final long bornNanos = System.nanoTime();
        /**
         * 出现时玩家正在转身：先跟着猜的落点走，停稳了再定在世界里
         */
        boolean landing;
        /**
         * 转得太快时先不显示，到这个时间（歌的进度）再出来。没有推迟就是最小值
         */
        long revealMs = Long.MIN_VALUE;
        boolean hidden;
        /**
         * 玩家转头超过了范围，正在追过去
         */
        boolean chasing;
        float yawSpeed;
        float pitchSpeed;
        /**
         * 字面朝哪。比位置慢半拍，走动时能看出是立体的
         */
        float faceYaw = Float.NaN;
        float facePitch;
        Vec3 at;
        long leaveMs;
        /**
         * 定在原地，放好之后不再动。这时 at 是字的底边中点
         */
        final boolean ground;
        /**
         * 地方小，字缩到几成
         */
        float shrink = 1;
        /**
         * 定在原地时：最下面在哪，连译文一共多高（像素）
         */
        final float bottom;
        final float height;
        /**
         * 附近的地面，算光和倒影用
         */
        @Nullable LyricFloor floor;
        @Nullable Vec3 floorAt;
        final float[] lights;
        /**
         * 到这个时间（歌的进度）字就都出完、也看清了，在这之前不能让人穿过去
         */
        final long doneMs;
        /**
         * 底边离地多高。悬在半空时是 NaN
         */
        float lift = Float.NaN;
        /**
         * 人跑得比预计的快，正以每秒几格往前让
         */
        float slide;
        /**
         * 正带着飞：在人的哪个方向、多远。这时位置每帧按人算
         */
        boolean riding;
        float rideYaw;
        float ridePitch;
        float gap;

        Floating(LyricTimeline.Line line, long leaveMs, int seed, LyricEffect effect, Camera camera) {
            Random random = LyricEffect.random(seed);
            this.effect = effect;
            this.leaveMs = leaveMs;
            this.seed = seed;
            this.ground = GeneralConfig.LYRIC_GROUND.get();
            float scatter = GeneralConfig.LYRIC_SCATTER.get() / 100f;
            float side = (random.nextFloat() - 0.5f) * scatter;
            float height = (random.nextFloat() - 0.5f) * scatter;
            // 设置页的面板占着左边，样例放到面板右边、歌曲卡片下面
            boolean beside = LyricPreview.beside();
            this.yaw = beside ? 20 + side * 6 : GeneralConfig.LYRIC_X.get() + (ground ? 0 : side * 40);
            this.pitch = beside ? 8 : MIDDLE_PITCH - GeneralConfig.LYRIC_Y.get() + height * 10;
            int setting = GeneralConfig.LYRIC_DISTANCE.get();
            float size = GeneralConfig.LYRIC_SIZE.get() / 100f;
            this.distance = setting;
            this.scalePerBlock = PIXEL * NORMAL_DISTANCE * size * (ground ? GROUND_SIZE : 1) / setting;
            int maxWidth = Math.max(60, (int) (MAX_WIDTH * setting / NORMAL_DISTANCE / size));
            if (ground) {
                maxWidth = Math.min(maxWidth, GROUND_WIDTH);
            }

            List<Glyph> plain = new ArrayList<>();
            for (LyricTimeline.Word word : line.words()) {
                split(word.text(), word.startMs(), 0, plain);
            }
            int rows = layout(plain, Math.min(maxWidth, MAX_WIDTH * 3 / 2), glyphs);
            this.top = -rows * LINE_HEIGHT / 2f;
            if (GeneralConfig.LYRIC_TRANSLATION.get()) {
                plain.clear();
                int length = Math.max(line.translation().length(), 1);
                split(line.translation(), line.startMs() + 120, Math.min(50, 900 / length), plain);
                rows = translation(plain, maxWidth);
            } else {
                rows = 0;
            }
            this.translationTop = -top + 3;
            this.bottom = translation.isEmpty() ? -top - GROUND_GAP : translationTop + (rows * LINE_HEIGHT - GROUND_GAP) * TRANSLATION_SCALE;
            this.height = bottom - top;
            this.lights = new float[glyphs.size()];
            int last = line.startMs();
            for (Glyph glyph : glyphs) {
                last = Math.max(last, glyph.atMs());
            }
            for (Glyph glyph : translation) {
                last = Math.max(last, glyph.atMs());
            }
            this.doneMs = Math.min(Math.max(last + READ_MS, line.startMs() + MIN_READ_MS), leaveMs);
            float half = Math.max(halfWidth(glyphs) * (effect == LyricEffect.SPACE ? SPACE_GAP : 1), halfWidth(translation) * TRANSLATION_SCALE);
            this.halfAngle = (float) Math.toDegrees(Math.atan(half * scalePerBlock));

            if (ground) {
                this.at = camera.position();
                // 正在转头，原来的地方又看不见了，就先等等，停下来再选
                this.hidden = !rushing && VIEW.speed() > TURNING && !stay(this, camera);
                if (!hidden && floor == null) {
                    settle(this, camera);
                }
                return;
            }
            anchor = null;
            this.landing = VIEW.speed() > TURNING;
            this.hidden = VIEW.speed() > TOO_FAST;
            float yaw = VIEW.yaw() + aim(this);
            float pitch = Math.clamp(VIEW.pitch() + this.pitch, -85, 85);
            this.distance = room(camera, yaw, pitch, setting);
            this.at = camera.position().add(Vec3.directionFromRotation(pitch, yaw).scale(distance));
        }

        private int translation(List<Glyph> plain, int maxWidth) {
            return layout(plain, (int) (Math.min(maxWidth, MAX_WIDTH * 3 / 2) / TRANSLATION_SCALE), translation);
        }
    }

    /**
     * 改了这些设置，就要重新选地方
     */
    private static int anchorKey() {
        return GeneralConfig.LYRIC_X.get() * 1000 + GeneralConfig.LYRIC_DISTANCE.get() * 2 + (LyricPreview.beside() ? 1 : 0);
    }

    private static LyricGround.Wish wish(Floating floating) {
        return new LyricGround.Wish(VIEW.yaw(), VIEW.pitch(), halfView(), Minecraft.getInstance().options.fov().get() / 2f, VIEW.yaw() + aim(floating),
                Math.max(GeneralConfig.LYRIC_DISTANCE.get() * GROUND_DISTANCE, 3), GeneralConfig.LYRIC_HEIGHT.get() / 10f);
    }

    private static LyricGround.Size size(Floating floating) {
        return new LyricGround.Size((float) Math.tan(Math.toRadians(floating.halfAngle)), floating.height * floating.scalePerBlock);
    }

    /**
     * 原来的地方还看得见，就放在原来的地方
     */
    private static boolean stay(Floating floating, Camera camera) {
        Minecraft minecraft = Minecraft.getInstance();
        if (anchor == null || minecraft.level == null || minecraft.player == null || anchorLevel != minecraft.level || anchorKey != anchorKey()) {
            return false;
        }
        LyricGround.Fit fit = LyricGround.stay(minecraft.level, minecraft.player, camera.position(), lead(floating), wish(floating), size(floating), anchor);
        if (fit == null) {
            return false;
        }
        put(floating, fit);
        return true;
    }

    /**
     * @return 照现在的速度，这句出完时人会往前走多远
     */
    private static Vec3 lead(Floating floating) {
        Vec3 lead = new Vec3(velocity.x, 0, velocity.z).scale(Math.max(floating.doneMs - clock, 0) / 1000.0);
        return lead.length() > MAX_LEAD ? lead.normalize().scale(MAX_LEAD) : lead;
    }

    /**
     * 给一句歌词选好地方放下，之后就不再动它
     */
    private static void settle(Floating floating, Camera camera) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }
        LyricGround.Wish wish = wish(floating);
        if (rushing) {
            floating.distance = wish.distance();
            aimRide(floating);
            floating.gap = floating.distance * RIDE_FAR;
            floating.shrink = open(floating, camera, 0);
            ride(floating, camera, 0);
            return;
        }
        if (stay(floating, camera)) {
            return;
        }
        Vec3 lead = lead(floating);
        LyricGround.Fit fit = LyricGround.find(minecraft.level, minecraft.player, camera.position(), lead, wish, size(floating));
        if (fit == null) {
            // 在天上，或者抬头看不到地：就定在眼前的半空，同样不跟人走
            float yaw = wish.aim();
            float pitch = Math.clamp(VIEW.pitch() + MIDDLE_PITCH, -85, 85);
            Vec3 way = Vec3.directionFromRotation(pitch, yaw);
            float ahead = (float) Math.max(lead.dot(way), 0);
            float wanted = wish.distance() + ahead * (1 + LyricGround.LEAD_MORE);
            float away = Math.clamp((float) LyricGround.reach(minecraft.level, minecraft.player, camera.position(), camera.position().add(way.scale(wanted + 1))) - 1, MIN_DISTANCE, wanted);
            float distance = (float) LyricGround.between(away, Math.max(away - ahead, away * 0.4f));
            Vec3 middle = camera.position().add(way.scale(away));
            float half = size(floating).halfWidth() * distance;
            float shrink = Math.clamp(Math.min(beside(middle, yaw - 90, half), beside(middle, yaw + 90, half)), 0.4f, 1);
            Vec3 bottom = middle.subtract(LyricGround.up(yaw, pitch).scale(size(floating).height() * distance * shrink / 2));
            fit = new LyricGround.Fit(new LyricGround.Spot(bottom, distance, yaw, pitch, 0, false), 0, shrink);
        }
        anchorLevel = minecraft.level;
        anchorKey = anchorKey();
        put(floating, fit);
    }

    private static void put(Floating floating, LyricGround.Fit fit) {
        anchor = fit.spot();
        floating.at = fit.bottom();
        floating.distance = fit.spot().distance();
        floating.shrink = fit.shrink();
        floating.faceYaw = fit.spot().yaw();
        floating.facePitch = fit.spot().lean();
        floating.lift = fit.spot().grounded() ? fit.gap() : Float.NaN;
        light(floating);
    }

    /**
     * 算好字照在附近地面上的光
     */
    private static void light(Floating floating) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        Matrix4f frame = new Matrix4f();
        stand(floating, frame);
        List<Vec3> lights = new ArrayList<>();
        for (Glyph glyph : floating.glyphs) {
            Vector3f at = frame.transformPosition(new Vector3f(glyph.x() + glyph.width() / 2f, floating.top + glyph.y() + LINE_HEIGHT / 2f, 0));
            lights.add(floating.at.add(at.x, at.y, at.z));
        }
        float half = size(floating).halfWidth() * floating.distance * floating.shrink;
        floating.floorAt = floating.at;
        floating.floor = new LyricFloor(level, floating.at, Vec3.directionFromRotation(0, floating.faceYaw + 180), half, lights);
    }

    /**
     * 定在原地的歌词每帧看一眼：飞得快就在前面带着飞；跑得比预计快，还没出完就往前让一让
     */
    private static void keepAhead(Floating floating, Camera camera, float seconds) {
        if (floating.hidden || seconds <= 0) {
            return;
        }
        if (rushing) {
            if (!floating.riding) {
                board(floating, camera);
            }
            ride(floating, camera, seconds);
        } else if (floating.riding) {
            // 慢下来了，就停在现在的地方
            floating.riding = false;
            floating.slide = 0;
        } else {
            slide(floating, camera, seconds);
        }
    }

    private static void aimRide(Floating floating) {
        floating.riding = true;
        floating.rideYaw = VIEW.yaw() + aim(floating);
        floating.ridePitch = Math.clamp(VIEW.pitch() + MIDDLE_PITCH, -85, 85);
        floating.yawSpeed = floating.pitchSpeed = 0;
        floating.floor = null;
        anchor = null;
    }

    private static Vec3 halfUp(Floating floating) {
        return LyricGround.up(floating.faceYaw, floating.facePitch).scale(size(floating).height() * floating.distance * floating.shrink / 2);
    }

    /**
     * 唱到一半飞起来了：看得见的从现在的位置接着走，看不见的直接挪到眼前
     */
    private static void board(Floating floating, Camera camera) {
        Vec3 offset = floating.at.add(halfUp(floating)).subtract(camera.position());
        aimRide(floating);
        double away = offset.length();
        if (away > MIN_DISTANCE && offset.dot(Vec3.directionFromRotation(floating.ridePitch, floating.rideYaw)) > away * 0.7) {
            floating.rideYaw = (float) Math.toDegrees(Math.atan2(-offset.x, offset.z));
            floating.ridePitch = (float) -Math.toDegrees(Math.asin(Math.clamp(offset.y / away, -1, 1)));
            floating.gap = (float) away / floating.shrink;
        } else {
            floating.gap = floating.distance * RIDE_FAR;
        }
    }

    /**
     * @return 前面有山或墙时，要拉近到几成才不会埋进去。飞得快，多看一点
     */
    private static float open(Floating floating, Camera camera, double approach) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return 1;
        }
        double margin = 1 + Math.max(approach, 0) * 0.15;
        Vec3 end = camera.position().add(Vec3.directionFromRotation(floating.ridePitch, floating.rideYaw).scale(floating.gap + margin));
        double room = LyricGround.reach(minecraft.level, minecraft.player, camera.position(), end) - margin;
        return Math.clamp((float) room, MIN_DISTANCE, Math.max(floating.gap, MIN_DISTANCE)) / floating.gap;
    }

    /**
     * 带着飞：人飞多快它就飞多快，只慢慢靠近一点，到这句收走时也不会撞上
     */
    private static void ride(Floating floating, Camera camera, float seconds) {
        double approach = velocity.dot(Vec3.directionFromRotation(floating.ridePitch, floating.rideYaw));
        float near = floating.distance * RIDE_NEAR;
        float far = floating.distance * RIDE_FAR;
        float left = Math.max((floating.leaveMs + leaveMs() - clock) / 1000f, 0.3f);
        floating.gap -= Math.clamp((float) approach, 0, Math.max(floating.gap - near, 0) / left) * seconds;
        floating.gap += (Math.clamp(floating.gap, near, far) - floating.gap) * (1 - (float) Math.exp(-4 * seconds));

        float yawOff = Mth.wrapDegrees(VIEW.yaw() + aim(floating) - floating.rideYaw);
        float pitchOff = Math.clamp(VIEW.pitch() + MIDDLE_PITCH, -85, 85) - floating.ridePitch;
        float yawGap = yawOff - Math.clamp(yawOff, -RIDE_YAW, RIDE_YAW);
        float pitchGap = pitchOff - Math.clamp(pitchOff, -RIDE_PITCH, RIDE_PITCH);
        floating.rideYaw += smoothStep(yawGap, floating.yawSpeed, 0.1f, seconds);
        floating.ridePitch = Math.clamp(floating.ridePitch + smoothStep(pitchGap, floating.pitchSpeed, 0.1f, seconds), -85, 85);
        floating.yawSpeed = smoothSpeed(yawGap, floating.yawSpeed, 0.1f, seconds);
        floating.pitchSpeed = smoothSpeed(pitchGap, floating.pitchSpeed, 0.1f, seconds);

        // 拉近时字跟着缩小，看起来一样大。躲开山要快，放回去可以慢
        float open = open(floating, camera, approach);
        floating.shrink += (open - floating.shrink) * (1 - (float) Math.exp((open < floating.shrink ? -14 : -3) * seconds));
        floating.faceYaw = floating.rideYaw;
        floating.facePitch = floating.ridePitch;
        floating.at = camera.position().add(Vec3.directionFromRotation(floating.ridePitch, floating.rideYaw).scale(floating.gap * floating.shrink)).subtract(halfUp(floating));
    }

    /**
     * 照这个速度，字没出完人就要走到跟前了，就顺着人走的方向往前让。来得及的话一动不动
     */
    private static void slide(Floating floating, Camera camera, float seconds) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }
        Vec3 offset = new Vec3(floating.at.x - camera.position().x, 0, floating.at.z - camera.position().z);
        Vec3 pace = new Vec3(velocity.x, 0, velocity.z);
        float left = (floating.doneMs - clock) / 1000f;
        double wanted = 0;
        if (left > 0 && offset.length() > 0.1 && pace.length() > 1) {
            double toward = pace.normalize().dot(offset.normalize());
            double stop = Math.max(floating.distance * floating.shrink * 0.5, 2);
            // 从旁边路过的不用让
            if (toward > 0.5) {
                double fine = Math.max(offset.length() - stop, 0) / left;
                wanted = Math.max(pace.length() - fine / toward, 0);
            }
        }
        floating.slide += (float) (wanted - floating.slide) * (1 - (float) Math.exp(-10 * seconds));
        if (floating.slide < 0.05f || pace.length() < 0.1) {
            return;
        }
        Vec3 way = pace.normalize();
        Vec3 next = floating.at.add(way.scale(floating.slide * seconds));
        if (LyricGround.inside(minecraft.level, minecraft.player, next.add(halfUp(floating)).add(way.scale(0.3)))) {
            // 前面是墙，人也过不去
            floating.slide = 0;
            return;
        }
        if (!Float.isNaN(floating.lift)) {
            double bottom = LyricGround.bottom(minecraft.level, minecraft.player, camera.position(), next, floating.lift);
            if (!Double.isNaN(bottom)) {
                next = next.add(0, (bottom - next.y) * (1 - Math.exp(-7 * seconds)), 0);
            }
        }
        floating.at = next;
        anchor = null;
        if (floating.floorAt == null || floating.floorAt.distanceTo(next) > 0.5) {
            light(floating);
        }
    }

    /**
     * 从字的像素到世界里的方向和大小，原点是底边中点
     */
    private static void stand(Floating floating, Matrix4f matrix) {
        float scale = floating.scalePerBlock * floating.distance * floating.shrink;
        matrix.rotateY((float) Math.toRadians(-floating.faceYaw)).rotateX((float) Math.toRadians(floating.facePitch))
                .scale(-scale, -scale, -scale).translate(0, -floating.bottom, 0);
    }

    /**
     * @return 往旁边伸 half 格，碰到墙之前能走几成
     */
    private static float beside(Vec3 middle, float yaw, float half) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null || LyricGround.inside(minecraft.level, minecraft.player, middle)) {
            return 1;
        }
        HitResult hit = minecraft.level.clip(new ClipContext(middle, middle.add(Vec3.directionFromRotation(0, yaw).scale(half + 0.1)),
                ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, minecraft.player));
        return hit.getType() == HitResult.Type.MISS ? 1 : ((float) hit.getLocation().distanceTo(middle) - 0.1f) / half;
    }

    private static float halfWidth(List<Glyph> glyphs) {
        float half = 0;
        for (Glyph glyph : glyphs) {
            half = Math.max(half, Math.abs(glyph.x()) + glyph.width());
        }
        return half;
    }

    private static void split(String text, int startMs, int stepMs, List<Glyph> out) {
        int[] points = text.codePoints().toArray();
        for (int i = 0; i < points.length; i++) {
            String each = Character.toString(points[i]);
            out.add(new Glyph(each, 0, 0, Minecraft.getInstance().font.width(each), startMs + i * stepMs));
        }
    }

    /**
     * 每行居中；太长就换行，英文只在空格处换
     *
     * @return 一共几行
     */
    private static int layout(List<Glyph> plain, int maxWidth, List<Glyph> out) {
        int total = plain.stream().mapToInt(Glyph::width).sum();
        if (total > maxWidth) {
            // 几行长短差不多，免得最后一行只剩一个词
            int rows = (total + maxWidth - 1) / maxWidth;
            maxWidth = Math.min(maxWidth, total / rows + 24);
        }
        int row = 0;
        int from = 0;
        while (from < plain.size()) {
            int width = 0;
            int to = from;
            int breakAt = -1;
            while (to < plain.size() && (width + plain.get(to).width() <= maxWidth || to == from)) {
                width += plain.get(to).width();
                int point = plain.get(to).text().codePointAt(0);
                to++;
                if (Character.isWhitespace(point) || point >= 0x2E80) {
                    breakAt = to;
                }
            }
            if (to < plain.size() && breakAt > from) {
                to = breakAt;
            }
            width = 0;
            for (int i = from; i < to; i++) {
                width += plain.get(i).width();
            }
            float x = -width / 2f;
            for (int i = from; i < to; i++) {
                Glyph glyph = plain.get(i);
                if (!glyph.text().isBlank()) {
                    out.add(new Glyph(glyph.text(), x, row * LINE_HEIGHT, glyph.width(), glyph.atMs()));
                }
                x += glyph.width();
            }
            from = to;
            row++;
        }
        return Math.max(row, 1);
    }

    private FloatingLyrics() {
    }

    public static void init() {
        LevelRenderEvents.COLLECT_SUBMITS.register(FloatingLyrics::submit);
    }

    private static void submit(LevelSubmitContext context) {
        Camera camera = Minecraft.getInstance().gameRenderer.mainCamera();
        long now = System.nanoTime();
        float passed = (now - lastFrame) / 1e9f;
        float seconds = Math.min(passed, 0.1f);
        lastFrame = now;
        // 没歌词时也要一直看着，下一句出来才知道人是不是在转身
        VIEW.update(camera.yRot(), camera.xRot(), seconds);
        Vec3 moved = camera.position().subtract(lastEye);
        lastEye = camera.position();
        if (seconds > 0) {
            // 传送不算走路。卡了一下的那帧走得多，要按真正过了多久算
            Vec3 pace = moved.length() > 8 && moved.length() / passed > 100 ? Vec3.ZERO : moved.scale(1 / passed);
            velocity = velocity.lerp(pace, 1 - Math.exp(-6 * seconds));
        }
        boolean gliding = Minecraft.getInstance().getCameraEntity() instanceof LivingEntity entity && entity.isFallFlying();
        rushing = velocity.length() > (gliding ? GLIDING : rushing ? RUSH_END : RUSH);

        SyncedMusicPlayer.Track track = SyncedMusicPlayer.forLyrics();
        boolean preview = LyricPreview.active();
        if (LyricStyle.current() != LyricStyle.FLOAT || track == null && !preview) {
            refresh();
            return;
        }
        long elapsed = preview ? LyricPreview.elapsedMs() : track.elapsedMs();
        clock = elapsed;
        update(preview ? LyricPreview.session() : track.session(), preview ? LyricPreview.LYRIC : track.lyric(), elapsed, camera);

        glow += (glowFor(camera) - glow) * (1 - (float) Math.exp(-1.5f * seconds));
        int color = color(track);
        for (Floating floating : SHOWN) {
            reveal(floating, elapsed, camera);
            follow(floating, camera, moved, seconds);
            draw(floating, elapsed, color, camera, context.poseStack(), context.submitNodeCollector());
        }
    }

    /**
     * 改了设置，当前这句按新的样子重新摆
     */
    public static void refresh() {
        SHOWN.clear();
        shownIndex = -1;
    }

    /**
     * @return 定在原地的歌词放下时离眼睛多远（格）
     */
    public static float anchorDistance() {
        return anchor == null ? GeneralConfig.LYRIC_DISTANCE.get() * GROUND_DISTANCE : anchor.distance();
    }

    /**
     * 唱完了就提前一点收，给下一句腾地方；还没唱完就等到下一句开始
     */
    private static long leaveAt(LyricTimeline.Line line, int next) {
        List<LyricTimeline.Word> words = line.words();
        int sung = words.isEmpty() ? line.startMs() : words.getLast().startMs() + 450;
        return Math.min(Math.max(Math.min(sung, next), (long) next - leaveMs()), (long) line.endMs() + LINGER_MS);
    }

    /**
     * 每句都在同一个地方时，上一句要走快点，不然和下一句叠着
     */
    private static int leaveMs() {
        return GeneralConfig.LYRIC_SCATTER.get() < 60 ? LEAVE_MS / 2 : LEAVE_MS;
    }

    private static int color(SyncedMusicPlayer.@Nullable Track track) {
        int chosen = LyricStyle.chosenColor();
        return chosen >= 0 ? chosen : track != null ? track.color() : LyricPreview.COLOR;
    }

    private static float glowFor(Camera camera) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return 1;
        }
        float sky = level.getBrightness(LightLayer.SKY, camera.blockPosition()) / 15f;
        float day = 1 - Math.clamp(level.getSkyDarken() / 8f, 0, 1);
        return Mth.lerp(sky * day, 1, DAY_GLOW);
    }

    private static void update(int playing, LyricTimeline lyric, long elapsed, Camera camera) {
        if (session != playing) {
            // 换歌或拖了进度
            session = playing;
            refresh();
        }
        List<LyricTimeline.Line> lines = lyric.lines();
        int index = lyric.indexAt(elapsed);
        if (index != shownIndex) {
            shownIndex = index;
            SHOWN.forEach(floating -> floating.leaveMs = Math.min(floating.leaveMs, elapsed));
            if (index >= 0) {
                LyricTimeline.Line line = lines.get(index);
                int next = index + 1 < lines.size() ? lines.get(index + 1).startMs() : Integer.MAX_VALUE;
                SHOWN.add(new Floating(line, leaveAt(line, next), playing * 31 + index, LyricEffect.forLine(playing, index), camera));
            }
        }
        SHOWN.removeIf(floating -> elapsed > floating.leaveMs + leaveMs());
    }

    private static void reveal(Floating floating, long elapsed, Camera camera) {
        if (floating.ground) {
            if (floating.hidden && (rushing || VIEW.speed() < TURNING || System.nanoTime() - floating.bornNanos > GROUND_HOLD_MS * 1_000_000L)) {
                settle(floating, camera);
                floating.hidden = false;
                floating.revealMs = elapsed;
            }
            return;
        }
        if (floating.hidden && (VIEW.speed() < TOO_FAST || System.nanoTime() - floating.bornNanos > HOLD_MS * 1_000_000L)) {
            floating.hidden = false;
            floating.revealMs = elapsed;
        }
    }

    /**
     * 第几个字什么时候出来。推迟过的一个接一个补上，追上之后按原来的时间
     */
    private static long shownAt(Floating floating, Glyph glyph, int index) {
        return floating.revealMs == Long.MIN_VALUE ? glyph.atMs() : Math.max(glyph.atMs(), floating.revealMs + (long) index * CATCH_UP_MS);
    }

    /**
     * @return 画面从中间到左右边是多少度
     */
    private static float halfView() {
        Minecraft minecraft = Minecraft.getInstance();
        double up = Math.tan(Math.toRadians(minecraft.options.fov().get() / 2.0));
        return (float) Math.toDegrees(Math.atan(up * minecraft.getWindow().getWidth() / Math.max(minecraft.getWindow().getHeight(), 1)));
    }

    /**
     * 该出现在视线左右多少度。句子长、位置又偏时往中间收，免得伸到画面外面
     */
    private static float aim(Floating floating) {
        float room = Math.max(halfView() - floating.halfAngle - 2, 0);
        return Math.clamp(floating.yaw, -room, room);
    }

    private static void follow(Floating floating, Camera camera, Vec3 moved, float seconds) {
        if (floating.ground) {
            keepAhead(floating, camera, seconds);
            return;
        }
        // 走路时歌词留在原地，看得出是立体的；骑马、飞行时跟着一起走，不然会被甩在后面
        double pace = seconds > 0 ? moved.length() / seconds : 0;
        double carry = moved.length() > 8 ? 1 : Math.clamp((pace - 6) / 6, 0, 1);
        floating.at = floating.at.add(moved.scale(carry));

        Vec3 offset = floating.at.subtract(camera.position());
        float distance = (float) offset.length();
        if (distance < 0.01f) {
            return;
        }
        float aim = aim(floating);
        if (GeneralConfig.LYRIC_PIN.get()) {
            float yaw = camera.yRot() + aim;
            float pitch = Math.clamp(camera.xRot() + floating.pitch, -85, 85);
            floating.at = camera.position().add(Vec3.directionFromRotation(pitch, yaw).scale(floating.distance));
            floating.faceYaw = yaw;
            floating.facePitch = pitch;
            return;
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-offset.x, offset.z));
        float pitch = (float) -Math.toDegrees(Math.asin(Math.clamp(offset.y / distance, -1, 1)));
        // 歌词离“视线会停下的地方”还差多少
        float yawOff = Mth.wrapDegrees(VIEW.yaw() - yaw);
        float pitchOff = VIEW.pitch() - pitch;
        float yawGap;
        float pitchGap;
        if (floating.landing) {
            yawGap = yawOff + aim;
            pitchGap = Math.clamp(VIEW.pitch() + floating.pitch, -85, 85) - pitch;
            float ease = 1 - (float) Math.exp(-12 * seconds);
            floating.distance += (room(camera, yaw + yawGap, pitch + pitchGap, GeneralConfig.LYRIC_DISTANCE.get()) - floating.distance) * ease;
            distance = floating.distance;
            if (floating.hidden) {
                // 还没显示，直接放到落点
                floating.yawSpeed = floating.pitchSpeed = 0;
                floating.faceYaw = yaw + yawGap;
                floating.facePitch = pitch + pitchGap;
                floating.at = camera.position().add(Vec3.directionFromRotation(floating.facePitch, floating.faceYaw).scale(distance));
                return;
            }
            boolean still = VIEW.speed() < TURNING / 2 && Math.abs(yawGap) < 2 && Math.abs(pitchGap) < 2;
            if (still || System.nanoTime() - floating.bornNanos > MAX_LANDING_SECONDS * 1e9) {
                floating.landing = false;
            }
        } else {
            // 能停留的范围跟着玩家定的位置挪；位置越偏，范围越小，免得跑出画面
            float right = aim;
            float up = GeneralConfig.LYRIC_Y.get();
            float yawRoom = FOLLOW_YAW - Math.abs(right) * 0.5f;
            float pitchRoom = FOLLOW_PITCH - Math.abs(up) * 0.4f;
            boolean outside = Math.abs(yawOff + right) > yawRoom || Math.abs(pitchOff - up) > pitchRoom;
            if (floating.chasing) {
                // 追就追到靠里一点，不停在画面边上
                yawRoom *= 0.4f;
                pitchRoom *= 0.6f;
            }
            yawGap = yawOff - Math.clamp(yawOff, -right - yawRoom, -right + yawRoom);
            pitchGap = pitchOff - Math.clamp(pitchOff, up - pitchRoom, up + pitchRoom);
            floating.chasing = outside || floating.chasing && (Math.abs(yawGap) > 0.5f || Math.abs(pitchGap) > 0.5f);
            distance = Math.clamp(distance, floating.distance * KEEP_AWAY, floating.distance * 1.5f);
        }
        // 起步和停下都是柔的，不会猛地一拽
        float smooth = floating.landing ? 0.07f : 0.13f;
        float yawStep = smoothStep(yawGap, floating.yawSpeed, smooth, seconds);
        float pitchStep = smoothStep(pitchGap, floating.pitchSpeed, smooth, seconds);
        if (seconds > 0) {
            floating.yawSpeed = smoothSpeed(yawGap, floating.yawSpeed, smooth, seconds);
            floating.pitchSpeed = smoothSpeed(pitchGap, floating.pitchSpeed, smooth, seconds);
        }
        yaw += yawStep;
        pitch = Math.clamp(pitch + pitchStep, -85, 85);
        floating.at = camera.position().add(Vec3.directionFromRotation(pitch, yaw).scale(distance));

        if (Float.isNaN(floating.faceYaw)) {
            floating.faceYaw = yaw;
            floating.facePitch = pitch;
        }
        // 6DoF 的字像真摆在那里，人走开了就能看到侧面，过一会儿才慢慢转过来
        boolean solid = floating.effect == LyricEffect.SPACE;
        float tilt = solid ? 30 : MAX_TILT;
        float turn = (float) Math.exp((solid ? -0.9 : -6) * seconds);
        floating.faceYaw = yaw + Math.clamp(Mth.wrapDegrees(floating.faceYaw - yaw) * turn, -tilt, tilt);
        floating.facePitch = pitch + Math.clamp((floating.facePitch - pitch) * turn, -tilt / 2, tilt / 2);
    }

    /**
     * 不会冲过头的弹簧：还差 gap 度，这一帧走多少
     */
    private static float smoothStep(float gap, float speed, float smooth, float seconds) {
        float rate = 2 / smooth;
        float decay = (float) Math.exp(-rate * seconds);
        return gap - (gap - (speed - rate * gap) * seconds) * decay;
    }

    private static float smoothSpeed(float gap, float speed, float smooth, float seconds) {
        float rate = 2 / smooth;
        float decay = (float) Math.exp(-rate * seconds);
        return (speed - rate * (speed - rate * gap) * seconds) * decay;
    }

    /**
     * 前面有墙就停在墙前面，看起来不像贴在墙里
     */
    private static float room(Camera camera, float yaw, float pitch, float distance) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return distance;
        }
        Vec3 from = camera.position();
        HitResult hit = minecraft.level.clip(new ClipContext(from, from.add(Vec3.directionFromRotation(pitch, yaw).scale(distance + 1)),
                ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, minecraft.player));
        float room = hit.getType() == HitResult.Type.MISS ? distance : (float) hit.getLocation().distanceTo(from) - 1;
        return Math.clamp(room, MIN_DISTANCE, distance);
    }

    private static void draw(Floating floating, long elapsed, int color, Camera camera, PoseStack pose, SubmitNodeCollector collector) {
        if (floating.hidden) {
            return;
        }
        float leaving = Math.clamp((elapsed - floating.leaveMs) / (float) leaveMs(), 0, 1);
        Vec3 offset = floating.at.subtract(camera.position());
        float scale = floating.scalePerBlock * floating.distance * floating.shrink;
        float strength = glow * GeneralConfig.LYRIC_GLOW.get() / 100f;
        int frame = (int) (System.nanoTime() / (1_000_000_000L / WIGGLE_FPS));
        int count = floating.glyphs.size();

        pose.pushPose();
        pose.translate(offset.x, offset.y, offset.z);
        pose.rotate(Axis.YN.rotationDegrees(floating.faceYaw));
        pose.rotate(Axis.XP.rotationDegrees(floating.facePitch));
        pose.scale(-scale, -scale, -scale);
        if (floating.ground) {
            // at 是底边
            pose.translate(0, -floating.bottom, 0);
        } else if (floating.effect == LyricEffect.SPACE) {
            // 整句也在慢慢转
            double time = elapsed / 1000.0 + floating.seed % 100;
            pose.rotate(Axis.YP.rotationDegrees((float) Math.sin(time * 0.7) * 17));
            pose.rotate(Axis.XP.rotationDegrees((float) Math.sin(time * 0.5 + 1) * 11));
            pose.rotate(Axis.ZP.rotationDegrees((float) Math.sin(time * 0.35 + 2) * 2.5f));
        }

        LyricFloor floor = LyricGlow.available() ? floating.floor : null;
        Vector3f floorAt = floor == null ? null : floor.look(camera.position());
        float shine = 64 * scale * scale * strength;

        pose.translate(0, floating.top, 0);
        Glyph last = null;
        for (int i = 0; i < count; i++) {
            Glyph glyph = floating.glyphs.get(i);
            long since = elapsed - shownAt(floating, glyph, i);
            if (since >= 0) {
                LyricEffect.Motion motion = floating.effect.at(since, elapsed, leaving, (i + 0.5f) / count, floating.seed * 1009L + i);
                if (floating.effect == LyricEffect.SPACE) {
                    motion.x += (glyph.x() + glyph.width() / 2f) * (SPACE_GAP - 1);
                }
                if (floating.ground) {
                    still(motion);
                    floating.lights[i] = Math.min(motion.alpha, 1) * motion.glow * shine;
                }
                glyph(pose, collector, glyph, motion, strength, color, frame * 7919L + i * 104729L + floating.seed, floating);
                if (motion.alpha > 0) {
                    last = glyph;
                }
            }
        }
        if (floating.effect == LyricEffect.TYPE && last != null && elapsed / 260 % 2 == 0) {
            // 打字机的光标跟在最后一个字后面
            int width = Minecraft.getInstance().font.width("_");
            LyricEffect.Motion motion = new LyricEffect.Motion();
            if (floating.ground) {
                still(motion);
            }
            glyph(pose, collector, new Glyph("_", last.x() + last.width() + 1, last.y(), width, 0), motion, strength, color, floating.seed, floating);
        }
        pose.translate(0, floating.translationTop - floating.top, 0);
        pose.scale(TRANSLATION_SCALE, TRANSLATION_SCALE, 1);
        for (int i = 0; i < floating.translation.size(); i++) {
            Glyph glyph = floating.translation.get(i);
            float shown = Math.clamp((elapsed - shownAt(floating, glyph, i)) / 200f, 0, 1);
            shown = shown * shown * (3 - 2 * shown);
            LyricEffect.Motion motion = new LyricEffect.Motion();
            motion.y = (1 - shown) * 5 - 4 * leaving;
            motion.alpha = shown * 0.85f * (1 - leaving);
            if (floating.ground) {
                still(motion);
            }
            glyph(pose, collector, glyph, motion, strength * 0.45f, color, frame * 6151L + i * 92821L + floating.seed, floating);
        }
        pose.popPose();
        if (floor != null && shine > 0) {
            LyricGlow.pool(collector.order(0), floor, new Vector3f(floorAt), floating.lights, color);
        }
    }

    /**
     * 定在原地的字是实心的，也不抖
     */
    private static void still(LyricEffect.Motion motion) {
        motion.thick = THICK * GeneralConfig.LYRIC_THICK.get() / 100f;
        motion.wiggle = 0;
    }

    /**
     * 眼睛在原点。字面朝着的方向背对眼睛，看到的就是背面
     */
    private static boolean behind(PoseStack pose) {
        Matrix4f matrix = pose.last().pose();
        Vector3f at = matrix.transformPosition(new Vector3f());
        return matrix.transformDirection(new Vector3f(0, 0, 1)).dot(at) > 0;
    }

    private static int darker(int color) {
        return (color >> 16 & 255) * 2 / 5 << 16 | (color >> 8 & 255) * 2 / 5 << 8 | (color & 255) * 2 / 5;
    }

    /**
     * 定在原地的字会被方块挡住，绕到背后看到的是反的字，和真的招牌一样
     */
    private static void glyph(PoseStack pose, SubmitNodeCollector collector, Glyph glyph, LyricEffect.Motion motion, float glow, int color, long seed, Floating floating) {
        boolean solid = floating.ground;
        float alpha = Math.min(motion.alpha, 1);
        // 太淡的字游戏不画，直接跳过
        if (alpha < 0.1f) {
            return;
        }
        // 每秒换 8 次姿势，中间不动，像手绘动画
        Random wiggle = new Random(seed);
        wiggle.nextInt();
        float swing = GeneralConfig.LYRIC_WIGGLE.get() / 100f * motion.wiggle;
        pose.pushPose();
        pose.translate(glyph.x() + glyph.width() / 2f + motion.x + (wiggle.nextFloat() - 0.5f) * 1.3f * swing,
                glyph.y() + motion.y + LINE_HEIGHT / 2f + (wiggle.nextFloat() - 0.5f) * 2.4f * swing, motion.z);
        pose.rotate(Axis.ZP.rotationDegrees(motion.angle + (wiggle.nextFloat() - 0.5f) * 14 * swing));
        // 游戏不画字的背面。翻过去时把字掉个头，厚度往另一边长
        boolean back = Math.cos(Math.toRadians(motion.turn)) * Math.cos(Math.toRadians(motion.nod)) < 0;
        pose.rotate(Axis.YP.rotationDegrees(motion.turn));
        pose.rotate(Axis.XP.rotationDegrees(motion.nod));
        if (solid) {
            back = behind(pose);
        } else if (back) {
            pose.rotate(Axis.YP.rotationDegrees(180));
        }
        float size = motion.size * (1 + (wiggle.nextFloat() - 0.5f) * 0.18f * swing);
        pose.scale(size * motion.stretch, size, 1);
        Font font = Minecraft.getInstance().font;
        String text = motion.text == null ? glyph.text() : motion.text;
        FormattedCharSequence sequence = motion.text == null ? glyph.shaped() : shape(text);
        float x = -(motion.text == null ? glyph.width() : font.width(text)) / 2f;
        float y = -4;
        glow *= motion.glow;
        if (solid && LyricGlow.available()) {
            if (floating.floor != null) {
                LyricGlow.mirror(new Matrix4f(pose.last().pose()), collector.order(0), font, text, x, y, floating.floor, glow, (int) (alpha * 255) << 24 | color);
            }
            LyricGlow.submit(pose, collector.order(0), font, text, x, y, Math.min((int) (alpha * glow * 255), 255) << 24 | color, true);
            if (motion.split > 0) {
                // 红蓝两层错开的影子，薄薄一片垫在后面
                int veil = (int) (alpha * 200) << 24;
                LyricGlow.solid(pose, collector.order(1), font, text, x - motion.split, y, motion.thick * 0.6f, veil | 0xFF2A55);
                LyricGlow.solid(pose, collector.order(1), font, text, x + motion.split, y, motion.thick * 0.6f, veil | 0x22E6FF);
            }
            LyricGlow.solid(pose, collector.order(2), font, text, x, y, motion.thick, (int) (alpha * 255) << 24 | color);
            pose.popPose();
            return;
        }
        if (solid && back) {
            pose.scale(-1, 1, 1);
        }
        Font.DisplayMode mode = solid ? Font.DisplayMode.NORMAL : Font.DisplayMode.SEE_THROUGH;
        // 亮的那面在前后哪一层：立着的字从背后看，离眼睛近的是另一面
        float front = solid && back ? -motion.thick : 0;
        OrderedSubmitNodeCollector behind = collector.order(0);
        if (LyricGlow.available()) {
            LyricGlow.submit(pose, behind, font, text, x, y, Math.min((int) (alpha * glow * 255), 255) << 24 | color, solid);
        } else if (alpha > 0.75f && glow > 0.02f) {
            pose.pushPose();
            // 这种光会挡住后面的东西，放到字的后面
            pose.translate(0, 0, solid ? back ? 0.3f : -motion.thick - 0.3f : 0);
            for (int i = 0; i < 8; i++) {
                double angle = Math.PI * 2 * i / 8;
                float radius = i % 2 == 0 ? 0.9f : 1.6f;
                behind.submitText(pose, x + (float) Math.cos(angle) * radius, y + (float) Math.sin(angle) * radius, sequence, false,
                        mode, LightCoordsUtil.FULL_BRIGHT, Math.min((int) (36 * (0.4f + 0.6f * glow)), 90) << 24 | color, 0, 0);
            }
            pose.popPose();
        }
        pose.translate(0, 0, front);
        if (motion.split > 0) {
            int veil = (int) (alpha * 200) << 24;
            collector.order(1).submitText(pose, x - motion.split, y, sequence, false, mode, LightCoordsUtil.FULL_BRIGHT, veil | 0xFF2A55, 0, 0);
            collector.order(2).submitText(pose, x + motion.split, y, sequence, false, mode, LightCoordsUtil.FULL_BRIGHT, veil | 0x22E6FF, 0, 0);
        }
        if (motion.thick > 0) {
            // 往后叠几层暗一点的字，侧着看就是厚度
            int side = (int) (alpha * 255) << 24 | darker(color);
            int layers = Math.max(Mth.ceil(motion.thick / 0.4f), 6);
            for (int i = layers; i >= 1; i--) {
                pose.pushPose();
                pose.translate(0, 0, (back ? motion.thick : -motion.thick) * i / layers);
                collector.order(1).submitText(pose, x, y, sequence, false, mode, LightCoordsUtil.FULL_BRIGHT, side, 0, 0);
                pose.popPose();
            }
        }
        collector.order(3).submitText(pose, x, y, sequence, motion.split <= 0 && motion.thick <= 0, mode, LightCoordsUtil.FULL_BRIGHT,
                (int) (alpha * 255) << 24 | 0xFFF6EE, 0, 0);
        pose.popPose();
    }
}
