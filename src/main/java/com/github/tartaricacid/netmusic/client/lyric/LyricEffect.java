package com.github.tartaricacid.netmusic.client.lyric;

import com.github.tartaricacid.netmusic.config.GeneralConfig;

import java.util.Random;

/**
 * 悬浮歌词的出场和退场。每个字单独算，单位是字体像素（一行高 11）
 */
public enum LyricEffect {
    POP("pop", 170),
    FLY("fly", 460),
    DROP("drop", 600),
    SLAM("slam", 340),
    FLIP("flip", 400),
    SPIN("spin", 500),
    WAVE("wave", 320),
    GLITCH("glitch", 420),
    TYPE("type", 1),
    FADE("fade", 260),
    /**
     * 六自由度：字在空间里翻滚着飞来，停下后还在慢慢漂
     */
    SPACE("6dof", 800),
    /**
     * 每句换一种
     */
    RANDOM("random", 1);

    private static final int GLITCH_STEP_MS = 45;
    private static final int GLITCH_EVERY_MS = 1300;
    private static final int GLITCH_BURST_MS = 140;
    private static final String NOISE = "#$%&@?!*+=<>/\\01";

    public final String id;
    private final int enterMs;

    LyricEffect(String id, int enterMs) {
        this.id = id;
        this.enterMs = enterMs;
    }

    public static LyricEffect current() {
        for (LyricEffect effect : values()) {
            if (effect.id.equalsIgnoreCase(GeneralConfig.LYRIC_EFFECT.get())) {
                return effect;
            }
        }
        return POP;
    }

    public static void step(int by) {
        GeneralConfig.LYRIC_EFFECT.set(values()[Math.floorMod(current().ordinal() + by, values().length)].id);
    }

    /**
     * @return 这一句用哪种。随机时相邻两句一定不同
     */
    static LyricEffect forLine(int song, int index) {
        LyricEffect chosen = current();
        return chosen == RANDOM ? values()[Math.floorMod(song * 7 + index * 3, RANDOM.ordinal())] : chosen;
    }

    /**
     * 一个字此刻的样子
     */
    static final class Motion {
        float x;
        float y;
        float size = 1;
        float stretch = 1;
        /**
         * 平面里转多少度
         */
        float angle;
        /**
         * 像翻牌一样转多少度
         */
        float turn;
        float alpha = 1;
        float glow = 1;
        /**
         * 红蓝两层错开多远，0 不分开
         */
        float split;
        /**
         * 离眼睛更近（正）或更远（负）
         */
        float z;
        /**
         * 点头方向转多少度
         */
        float nod;
        /**
         * 字有多厚，0 是一张纸
         */
        float thick;
        /**
         * 手绘抖动留几成
         */
        float wiggle = 1;
        /**
         * 不为空时先显示这个字
         */
        String text;
    }

    /**
     * @param since   这个字唱到之后过了多久
     * @param elapsed 歌放到哪了
     * @param leaving 退场进度，0 还没开始
     * @param place   这个字在整句里排在哪，0 到 1
     */
    Motion at(long since, long elapsed, float leaving, float place, long seed) {
        Motion motion = new Motion();
        float in = Math.min(since * GeneralConfig.LYRIC_SPEED.get() / 100f / enterMs, 1);
        float left = 1 - in;
        Random random = random(seed);
        switch (this) {
            case POP -> {
                // 一出来就偏大，马上落回原来的大小
                motion.size = 1 + 0.55f * left * left;
                motion.alpha = Math.min(in * 3, 1);
            }
            case FLY -> {
                float side = random.nextBoolean() ? 1 : -1;
                float away = 1 - overshoot(in);
                motion.x = side * (70 + random.nextFloat() * 50) * away;
                motion.y = (random.nextFloat() - 0.5f) * 80 * away;
                motion.angle = side * (30 + random.nextFloat() * 60) * away;
                motion.alpha = Math.min(in * 2.5f, 1);
            }
            case DROP -> {
                motion.y = -48 * (1 - bounce(in));
                motion.angle = (random.nextFloat() - 0.5f) * 50 * left * left;
                motion.alpha = Math.min(in * 5, 1);
            }
            case SLAM -> {
                float fall = Math.min(in / 0.55f, 1);
                float shake = in < 0.55f ? 0 : left / 0.45f;
                motion.size = 1 + 3.2f * (1 - fall * fall);
                motion.alpha = fall * fall;
                motion.x = (float) Math.sin(since * 0.11) * 2.4f * shake;
                motion.y = (float) Math.cos(since * 0.15) * 2 * shake;
                motion.glow = 1 + 1.6f * shake;
            }
            case FLIP -> {
                motion.turn = 90 * (1 - overshoot(in));
                motion.alpha = Math.min(in * 4, 1);
            }
            case SPIN -> {
                float away = left * left * left;
                double around = away * Math.PI * 2 + random.nextFloat() * 0.6;
                motion.x = (float) Math.cos(around) * 40 * away;
                motion.y = (float) Math.sin(around) * 40 * away;
                motion.angle = -400 * away;
                motion.size = Math.max(1 - away, 0.05f);
                motion.alpha = Math.min(in * 3, 1);
            }
            case WAVE -> {
                motion.y = 9 * left * left + (float) Math.sin(elapsed * 0.0042 - place * 7) * 2.6f * in;
                motion.alpha = in;
            }
            case SPACE -> space(motion, in, elapsed, random);
            case GLITCH -> glitch(motion, in, elapsed, leaving, seed);
            case FADE -> motion.alpha = in * in * (3 - 2 * in);
            default -> {
            }
        }
        if (leaving > 0) {
            leave(motion, leaving, place, random);
        }
        return motion;
    }

    private void leave(Motion motion, float leaving, float place, Random random) {
        float late = leaving * leaving;
        switch (this) {
            case FLY -> {
                float side = place < 0.5f ? -1 : 1;
                motion.x += side * (60 + random.nextFloat() * 60) * late;
                motion.y += (random.nextFloat() - 0.5f) * 50 * late;
                motion.angle += side * 50 * late;
                motion.alpha *= 1 - late;
            }
            case DROP -> {
                float start = random.nextFloat() * 0.35f;
                float fall = Math.max(leaving - start, 0) / (1 - start);
                motion.y += 55 * fall * fall;
                motion.angle += (random.nextFloat() - 0.5f) * 120 * fall * fall;
                motion.alpha *= 1 - fall * fall;
            }
            case SLAM -> {
                motion.size *= 1 + 0.8f * late;
                motion.alpha *= 1 - leaving;
            }
            case FLIP -> {
                motion.turn -= 90 * late;
                motion.alpha *= 1 - late;
            }
            case SPIN -> {
                motion.angle += 200 * late;
                motion.size *= 1 - 0.9f * late;
                motion.alpha *= 1 - late;
            }
            case SPACE -> {
                motion.x += (random.nextFloat() - 0.5f) * 120 * late;
                motion.y += (random.nextFloat() - 0.5f) * 90 * late;
                motion.z += (random.nextFloat() - 0.6f) * 160 * late;
                motion.nod += (random.nextFloat() - 0.5f) * 260 * late;
                motion.turn += (random.nextFloat() - 0.5f) * 260 * late;
                motion.angle += (random.nextFloat() - 0.5f) * 160 * late;
                motion.alpha *= 1 - late;
            }
            // 从最后一个字往前删
            case TYPE -> motion.alpha = leaving > 1 - place ? 0 : 1;
            case GLITCH -> motion.alpha *= random.nextFloat() < leaving ? 0 : 1;
            default -> {
                motion.y -= 4 * leaving;
                motion.alpha *= 1 - leaving;
            }
        }
    }

    private static void space(Motion motion, float in, long elapsed, Random random) {
        float away = (1 - in) * (1 - in) * (1 - in);
        float phase = random.nextFloat() * 6.28f;
        double time = elapsed / 1000.0;
        // 每个字停的深浅不同，走动时前后会错开
        motion.x = (random.nextFloat() - 0.5f) * 170 * away + (float) Math.sin(time * 0.9 + phase) * 0.7f;
        motion.y = (random.nextFloat() - 0.5f) * 130 * away + (float) Math.sin(time * 1.3 + phase * 2) * 1.3f;
        motion.z = (random.nextFloat() - 0.45f) * 260 * away + (random.nextFloat() - 0.5f) * 8 + (float) Math.sin(time * 0.8 + phase * 3) * 2.5f;
        motion.nod = (random.nextFloat() - 0.5f) * 500 * away + (float) Math.sin(time * 1.1 + phase) * 16;
        motion.turn = (random.nextFloat() - 0.5f) * 500 * away + (float) Math.cos(time * 0.9 + phase * 2) * 21;
        motion.angle = (random.nextFloat() - 0.5f) * 300 * away + (float) Math.sin(time * 0.7 + phase * 3) * 6;
        motion.alpha = Math.min(in * 3, 1);
        motion.thick = 2.4f;
        // 光太亮会把侧面盖住
        motion.glow = 0.55f;
        motion.wiggle = 0.15f;
    }

    /**
     * 画面隔几十毫秒跳一次，中间不动，才像信号坏了
     */
    private static void glitch(Motion motion, float in, long elapsed, float leaving, long seed) {
        Random now = random(seed * 31 + elapsed / GLITCH_STEP_MS);
        // 平时也留一点点错位
        motion.split = 0.5f;
        boolean burst = elapsed % GLITCH_EVERY_MS < GLITCH_BURST_MS && now.nextFloat() < 0.45f;
        float power = Math.max(Math.max(1 - in, leaving), burst ? 0.55f : 0);
        if (power <= 0) {
            return;
        }
        motion.x = (now.nextFloat() - 0.5f) * 16 * power;
        motion.y = now.nextFloat() < 0.3f ? (now.nextFloat() - 0.5f) * 9 * power : 0;
        motion.stretch = now.nextFloat() < 0.3f ? 1 + (now.nextFloat() - 0.4f) * 1.2f * power : 1;
        motion.split = 0.5f + 3.2f * power;
        motion.glow = 0.6f + now.nextFloat() * 0.9f;
        motion.alpha = now.nextFloat() < 0.3f * power ? 0.25f : 1;
        if (now.nextFloat() < (burst ? 0.3f : power * 1.2f)) {
            motion.text = String.valueOf(NOISE.charAt(now.nextInt(NOISE.length())));
        }
    }

    /**
     * 编号相邻时，Random 出来的头几个数几乎一样，先打散
     */
    static Random random(long seed) {
        long mixed = seed * 0x9E3779B97F4A7C15L;
        return new Random(mixed ^ mixed >>> 32);
    }

    /**
     * 冲过头一点再回来
     */
    private static float overshoot(float t) {
        float back = t - 1;
        return 1 + 2.4f * back * back * back + 1.4f * back * back;
    }

    private static float bounce(float t) {
        if (t < 1 / 2.75f) {
            return 7.5625f * t * t;
        }
        float at = t < 2 / 2.75f ? 1.5f : t < 2.5f / 2.75f ? 2.25f : 2.625f;
        float floor = t < 2 / 2.75f ? 0.75f : t < 2.5f / 2.75f ? 0.9375f : 0.984375f;
        t -= at / 2.75f;
        return 7.5625f * t * t + floor;
    }
}
