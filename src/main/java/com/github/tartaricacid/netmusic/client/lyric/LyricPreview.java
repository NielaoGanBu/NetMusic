package com.github.tartaricacid.netmusic.client.lyric;

import com.github.tartaricacid.netmusic.api.lyric.LyricTimeline;
import com.github.tartaricacid.netmusic.client.gui.LyricSettingsScreen;
import net.minecraft.client.Minecraft;

/**
 * 歌词设置页开着时循环放的几句样例。真歌会碰上间奏，半天看不到字
 */
public final class LyricPreview {
    static final int COLOR = 0xFFB45A;
    private static final int LOOP_MS = 9000;
    static final LyricTimeline LYRIC = LyricTimeline.parse("""
            {"yrc":{"lyric":"[200,2700](200,220,0)晚(420,220,0)风(640,260,0)路(900,260,0)过(1160,300,0)山(1460,300,0)坡(1760,300,0)的(2060,300,0)灯(2360,500,0)火\\n[3100,2700](3100,350,0)The (3450,400,0)music (3850,450,0)box (4300,400,0)keeps (4700,700,0)playing\\n[6100,2600](6100,280,0)我(6380,280,0)们(6660,280,0)在(6940,280,0)方(7220,280,0)块(7500,280,0)上(7780,280,0)听(8060,600,0)歌"},
            "tlyric":{"lyric":"[00:00.20]Evening wind over the lit hillside\\n[00:03.10]唱片机一直转着\\n[00:06.10]Listening on top of the blocks"}}""");

    private static long start = System.nanoTime();
    private static int round;

    private LyricPreview() {
    }

    public static boolean active() {
        return Minecraft.getInstance().gui.screen() instanceof LyricSettingsScreen;
    }

    /**
     * @return 是不是要给设置页左边的面板让位置
     */
    static boolean beside() {
        return Minecraft.getInstance().gui.screen() instanceof LyricSettingsScreen screen && !screen.placing();
    }

    /**
     * 从第一句重新放，换了效果马上就能看到
     */
    public static void restart() {
        round += (int) (now() / LOOP_MS) + 1;
        start = System.nanoTime();
    }

    private static long now() {
        return (System.nanoTime() - start) / 1_000_000L;
    }

    static long elapsedMs() {
        return now() % LOOP_MS;
    }

    /**
     * 每循环一遍换一个，和真歌的编号（正数）不会撞上
     */
    static int session() {
        return -1 - (round + (int) (now() / LOOP_MS) & 0xFFFF);
    }
}
