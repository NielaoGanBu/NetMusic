package com.github.tartaricacid.netmusic.client.lyric;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * 屏幕右侧的歌曲卡片：封面、歌名、歌手和进度。走近唱片机时滑出来，走远了收回去
 */
public final class SongCard {
    private static final int WIDTH = 150;
    private static final int HEIGHT = 50;
    /**
     * 上面留给药水效果图标
     */
    private static final int TOP = 56;
    private static final int COVER = 28;
    private static final int PAD = 6;
    private static final int[] BAR_HEIGHTS = {4, 7, 9, 6, 4};

    private static SyncedMusicPlayer.@Nullable Track shown;
    private static float appear;
    private static long lastFrame;

    private SongCard() {
    }

    public static void init() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "song_card"), SongCard::extract);
    }

    private static void extract(GuiGraphicsExtractor graphics) {
        SyncedMusicPlayer.Track track = GeneralConfig.SONG_CARD.get() ? SyncedMusicPlayer.nearby() : null;
        long now = System.nanoTime();
        float seconds = Math.min((now - lastFrame) / 1e9f, 0.1f);
        lastFrame = now;
        appear += ((track != null ? 1 : 0) - appear) * (1 - (float) Math.exp(-9 * seconds));
        if (track != null) {
            shown = track;
        }
        if (shown == null || appear < 0.02f) {
            shown = null;
            return;
        }
        graphics.pose().pushMatrix();
        graphics.pose().translate(graphics.guiWidth() - (WIDTH + 5) * appear, TOP);
        draw(graphics, Minecraft.getInstance().font, shown);
        graphics.pose().popMatrix();
    }

    private static void draw(GuiGraphicsExtractor graphics, Font font, SyncedMusicPlayer.Track track) {
        int color = 0xFF000000 | track.color();
        panel(graphics);

        CoverArt cover = track.cover();
        if (cover == null) {
            graphics.fill(PAD, PAD, PAD + COVER, PAD + COVER, 0xFF2B2E36);
            graphics.text(font, "♪", PAD + (COVER - font.width("♪")) / 2, PAD + 10, color, false);
        } else {
            graphics.blit(cover.texture().textureView(), cover.texture().sampler(), PAD, PAD, PAD + COVER, PAD + COVER, 0, 1, 0, 1);
            int veil = (int) (Math.max(1 - cover.ageSeconds() / 0.35f, 0) * 255);
            if (veil > 0) {
                graphics.fill(PAD, PAD, PAD + COVER, PAD + COVER, veil << 24 | 0x2B2E36);
            }
        }

        long elapsed = Math.clamp(track.elapsedMs(), 0, track.durationMs());
        double beat = System.nanoTime() / 1e9;
        int barsLeft = WIDTH - PAD - BAR_HEIGHTS.length * 3 + 1;
        for (int i = 0; i < BAR_HEIGHTS.length; i++) {
            int height = 2 + (int) Math.round((BAR_HEIGHTS[i] - 2) * (0.5 + 0.5 * Math.sin(beat * (5.3 + i * 1.1) + i * 2.1)));
            graphics.fill(barsLeft + i * 3, PAD + 5 - height / 2, barsLeft + i * 3 + 2, PAD + 5 - height / 2 + height, color);
        }

        // 服务器发来的是“歌名 - 歌手”
        String name = track.songName();
        int split = name.lastIndexOf(" - ");
        String title = split > 0 ? name.substring(0, split) : name;
        String artist = split > 0 ? name.substring(split + 3) : "";
        int textLeft = PAD + COVER + 6;
        text(graphics, font, title, textLeft, PAD + (artist.isEmpty() ? 10 : 3), barsLeft - 5 - textLeft, 0xFFFFFFFF);
        text(graphics, font, artist, textLeft, PAD + 16, WIDTH - PAD - textLeft, 0xFFB4B8C2);

        String played = time(elapsed);
        String left = "-" + time(track.durationMs() - elapsed);
        int y = HEIGHT - PAD - 5;
        small(graphics, font, played, PAD, y);
        small(graphics, font, left, WIDTH - PAD - font.width(left) * 0.7f, y);
        int lineLeft = PAD + 22;
        int lineRight = WIDTH - PAD - 25;
        graphics.fill(lineLeft, y + 1, lineRight, y + 4, 0x38FFFFFF);
        graphics.fill(lineLeft, y + 1, lineLeft + Math.round((lineRight - lineLeft) * (elapsed / (float) Math.max(track.durationMs(), 1))), y + 4, color);
    }

    /**
     * 半透明底，四角缺两级当圆角
     */
    private static void panel(GuiGraphicsExtractor graphics) {
        int color = 0xB014161B;
        graphics.fill(3, 0, WIDTH - 3, 1, color);
        graphics.fill(1, 1, WIDTH - 1, 3, color);
        graphics.fill(0, 3, WIDTH, HEIGHT - 3, color);
        graphics.fill(1, HEIGHT - 3, WIDTH - 1, HEIGHT - 1, color);
        graphics.fill(3, HEIGHT - 1, WIDTH - 3, HEIGHT, color);
    }

    /**
     * 放不下就来回滚动
     */
    private static void text(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int room, int color) {
        int over = font.width(text) - room;
        if (over <= 0) {
            graphics.text(font, text, x, y, color, false);
            return;
        }
        double period = 3 + over / 12.0;
        double phase = System.nanoTime() / 1e9 % (period * 2) / period;
        double along = Math.clamp((phase > 1 ? 2 - phase : phase) * 1.4 - 0.2, 0, 1);
        graphics.enableScissor(x, y - 1, x + room, y + 10);
        graphics.text(font, text, x - (int) Math.round(over * along), y, color, false);
        graphics.disableScissor();
    }

    private static void small(GuiGraphicsExtractor graphics, Font font, String text, float x, float y) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(x, y);
        graphics.pose().scale(0.7f, 0.7f);
        graphics.text(font, text, 0, 0, 0xFFB4B8C2, false);
        graphics.pose().popMatrix();
    }

    private static String time(long ms) {
        long seconds = Math.max(ms, 0) / 1000;
        return "%d:%02d".formatted(seconds / 60, seconds % 60);
    }
}
