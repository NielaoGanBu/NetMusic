package com.github.tartaricacid.netmusic.client.lyric;

/**
 * 猜玩家转头最后停在哪。
 * 人转头先快后慢，曲线的样子差不多固定：知道已经转了多少、多快、在加速还是减速，就能算出转到第几成了。
 */
final class ViewPredictor {
    private static final float MAX_YAW = 80;
    private static final float MAX_PITCH = 40;

    private final Axis yaw = new Axis(MAX_YAW);
    private final Axis pitch = new Axis(MAX_PITCH);
    private boolean started;

    void update(float newYaw, float newPitch, float seconds) {
        float step = wrap(newYaw - yaw.now);
        if (!started || Math.abs(step) > 100) {
            // 刚进游戏或被传送，不算转头
            started = true;
            yaw.reset(newYaw);
            pitch.reset(newPitch);
        } else if (seconds > 0) {
            yaw.update(step, seconds);
            pitch.update(newPitch - pitch.now, seconds);
            yaw.now = newYaw;
        }
    }

    /**
     * @return 每秒转多少度
     */
    float speed() {
        return (float) Math.hypot(yaw.quick, pitch.quick);
    }

    /**
     * @return 停下时大约朝向哪
     */
    float yaw() {
        return yaw.now + yaw.ahead();
    }

    float pitch() {
        return Math.clamp(pitch.now + pitch.ahead(), -90, 90);
    }

    static float wrap(float degrees) {
        return degrees - 360 * (float) Math.floor((degrees + 180) / 360);
    }

    private static final class Axis {
        /**
         * 鼠标的数据一跳一跳的，连着抹平三遍（秒）。角度、速度、加速度取自同一条抹平的线，才对得上
         */
        private static final float SMOOTH = 0.014f;
        /**
         * 比这还慢（度/秒）就当没在转
         */
        private static final float STILL = 15;
        /**
         * 一直匀速转的人不会马上停，最多往前猜这么久（秒）
         */
        private static final float MAX_SECONDS = 0.25f;

        private final float max;
        float now;
        float quick;
        /**
         * 这一次转头已经转了多少，后面三个是抹平一、二、三遍的
         */
        private float turned;
        private float once;
        private float twice;
        private float thrice;

        Axis(float max) {
            this.max = max;
        }

        void reset(float at) {
            now = at;
            quick = 0;
            begin(0);
        }

        private void begin(float step) {
            turned = step;
            once = twice = thrice = 0;
        }

        void update(float step, float seconds) {
            now += step;
            float ease = 1 - (float) Math.exp(-seconds / SMOOTH);
            quick += (step / seconds - quick) * ease;
            // 停住或者往回转，就从头算
            if (Math.abs(quick) < STILL && Math.abs(step / seconds) < STILL || turned * step < 0) {
                begin(step);
            } else {
                turned += step;
            }
            once += (turned - once) * ease;
            twice += (once - twice) * ease;
            thrice += (twice - thrice) * ease;
        }

        float ahead() {
            float speed = (twice - thrice) / SMOOTH;
            float acceleration = (once - 2 * twice + thrice) / (SMOOTH * SMOOTH);
            if (Math.abs(quick) < STILL || speed * thrice <= 0) {
                return 0;
            }
            float shape = thrice * acceleration / (speed * speed);
            // shape 随进度一路变小，二分找出转到第几成
            float low = 0.34f;
            float high = 1;
            for (int i = 0; i < 10; i++) {
                float middle = (low + high) / 2;
                if (shape(middle) > shape) {
                    low = middle;
                } else {
                    high = middle;
                }
            }
            float left = thrice / along(low) - turned;
            float limit = Math.min(Math.abs(quick) * MAX_SECONDS, max);
            return turned > 0 ? Math.clamp(left, 0, limit) : Math.clamp(left, -limit, 0);
        }

        /**
         * 转头的标准曲线：时间过了 t，角度走完多少
         */
        private static float along(float t) {
            return t * t * t * (10 - 15 * t + 6 * t * t);
        }

        private static float shape(float t) {
            float speed = 30 * t * t * (1 - t) * (1 - t);
            return along(t) * 60 * t * (1 - t) * (1 - 2 * t) / (speed * speed);
        }
    }
}
