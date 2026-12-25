package com.github.tartaricacid.netmusic.client.audio;

import com.github.tartaricacid.netmusic.config.GeneralConfig;
import com.github.tartaricacid.netmusic.network.message.MusicStartMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 声音随距离怎么变小，玩家自己画。
 * 第一个点在 0 格；最后一个点的距离是“变成背景音”的地方，它的音量就是背景音的音量。
 */
public record SoundCurve(List<Point> points) {
    public static final int MIN_NEAR = 8;
    public static final int MAX_NEAR = 256;
    public static final int MAX_POINTS = 7;
    private static final int BACKGROUND_VOLUME = 20;

    /**
     * @param distance 离唱片机多少格
     * @param volume   音量（%）
     */
    public record Point(int distance, int volume) {
    }

    private static String cachedText = "";
    private static int cachedNear;
    private static SoundCurve cached = standard(64);

    public SoundCurve {
        points = List.copyOf(points);
    }

    /**
     * 没调过的人用这条：到服务器给的近处范围为止，直直地降到背景音
     */
    public static SoundCurve standard(int near) {
        return new SoundCurve(List.of(new Point(0, 100), new Point(near, BACKGROUND_VOLUME)));
    }

    /**
     * @return 玩家自己画的；没画过或者写坏了，就用默认的
     */
    public static synchronized SoundCurve current(MusicStartMessage.Range range) {
        String text = GeneralConfig.MUSIC_CURVE.get();
        if (!text.equals(cachedText) || range.near() != cachedNear) {
            cachedText = text;
            cachedNear = range.near();
            cached = parse(text, range.near());
        }
        return cached;
    }

    private static SoundCurve parse(String text, int near) {
        List<Point> points = new ArrayList<>();
        try {
            for (String each : text.strip().split("\\s+")) {
                String[] parts = each.split(":");
                points.add(new Point(Integer.parseInt(parts[0]), Math.clamp(Integer.parseInt(parts[1]), 0, 100)));
            }
        } catch (RuntimeException e) {
            return standard(near);
        }
        boolean good = points.size() >= 2 && points.size() <= MAX_POINTS && points.getFirst().distance == 0
                && points.getLast().distance >= MIN_NEAR && points.getLast().distance <= MAX_NEAR;
        for (int i = 1; good && i < points.size(); i++) {
            good = points.get(i).distance > points.get(i - 1).distance;
        }
        return good ? new SoundCurve(points) : standard(near);
    }

    public void save() {
        GeneralConfig.MUSIC_CURVE.set(points.stream().map(point -> point.distance + ":" + point.volume).collect(Collectors.joining(" ")));
    }

    public int near() {
        return points.getLast().distance;
    }

    /**
     * 换一个变背景音的距离，中间的点按比例跟着挪，形状不变
     */
    public SoundCurve withNear(int near) {
        near = Math.clamp(near, MIN_NEAR, MAX_NEAR);
        List<Point> moved = new ArrayList<>();
        int last = points.size() - 1;
        for (int i = 0; i <= last; i++) {
            int at = Math.round(points.get(i).distance * (float) near / near());
            // 挤在一起时也要留出先后
            at = i == 0 ? 0 : i == last ? near : Math.clamp(at, moved.getLast().distance + 1, near - (last - i));
            moved.add(new Point(at, points.get(i).volume));
        }
        return new SoundCurve(moved);
    }

    public SoundCurve withVolume(int index, int volume) {
        List<Point> changed = new ArrayList<>(points);
        changed.set(index, new Point(points.get(index).distance, Math.clamp(volume, 0, 100)));
        return new SoundCurve(changed);
    }

    /**
     * 点和点之间用平滑的线连起来，不会冒过两头的点
     *
     * @param background 关掉背景音时，到头就完全没有声音
     * @return 0 到 1
     */
    public float at(float distance, boolean background) {
        int last = points.size() - 1;
        if (distance >= near()) {
            return volume(last, background);
        }
        int i = 0;
        while (i < last - 1 && distance >= points.get(i + 1).distance) {
            i++;
        }
        float width = points.get(i + 1).distance - points.get(i).distance;
        float t = Math.clamp((distance - points.get(i).distance) / width, 0, 1);
        float from = volume(i, background);
        float to = volume(i + 1, background);
        float tt = t * t;
        float ttt = tt * t;
        float value = (2 * ttt - 3 * tt + 1) * from + (ttt - 2 * tt + t) * width * slope(i, background)
                + (3 * tt - 2 * ttt) * to + (ttt - tt) * width * slope(i + 1, background);
        return Math.clamp(value, 0, 1);
    }

    private float volume(int index, boolean background) {
        return index == points.size() - 1 && !background ? 0 : points.get(index).volume / 100f;
    }

    private float step(int index, boolean background) {
        return (volume(index + 1, background) - volume(index, background)) / (points.get(index + 1).distance - points.get(index).distance);
    }

    /**
     * 每个点上的斜率。两边一升一降时取 0，线才不会冲过头
     */
    private float slope(int index, boolean background) {
        if (index == 0) {
            return step(0, background);
        }
        if (index == points.size() - 1) {
            return step(index - 1, background);
        }
        float before = step(index - 1, background);
        float after = step(index, background);
        return before * after <= 0 ? 0 : 2 * before * after / (before + after);
    }
}
