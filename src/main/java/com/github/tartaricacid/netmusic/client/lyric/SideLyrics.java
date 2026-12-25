package com.github.tartaricacid.netmusic.client.lyric;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.api.lyric.LyricTimeline;
import com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer;
import com.github.tartaricacid.netmusic.client.gui.LyricSettingsScreen;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.List;

/**
 * 屏幕左侧的滚动歌词，当前这句按唱到的位置一路亮过去
 */
public final class SideLyrics {
    private static final int LEFT = 10;
    private static final int LINE_HEIGHT = 15;
    private static final int BEFORE = 1;
    private static final int AFTER = 3;
    private static final int SCROLL_MS = 280;
    private static final float CURRENT_SCALE = 1.25f;

    private SideLyrics() {
    }

    public static void init() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "side_lyrics"), SideLyrics::extract);
    }

    private static void extract(GuiGraphicsExtractor graphics) {
        SyncedMusicPlayer.Track track = LyricStyle.current() == LyricStyle.SIDE ? SyncedMusicPlayer.forLyrics() : null;
        boolean preview = LyricPreview.active() && LyricStyle.current() == LyricStyle.SIDE;
        if (!preview && (track == null || track.lyric().lines().isEmpty())) {
            return;
        }
        LyricTimeline lyric = preview ? LyricPreview.LYRIC : track.lyric();
        Font font = Minecraft.getInstance().font;
        List<LyricTimeline.Line> lines = lyric.lines();
        long elapsed = preview ? LyricPreview.elapsedMs() : track.elapsedMs();
        int index = lyric.indexAt(elapsed);
        float arrived = index < 0 ? 1 : Math.clamp((elapsed - lines.get(index).startMs()) / (float) SCROLL_MS, 0, 1);
        arrived = 1 - (1 - arrived) * (1 - arrived);
        int room = graphics.guiWidth() * 2 / 5;
        float top = graphics.guiHeight() * 0.3f;

        for (int i = Math.max(0, index - BEFORE - 1); i <= index + AFTER && i < lines.size(); i++) {
            LyricTimeline.Line line = lines.get(i);
            float place = i - index + 1 - arrived;
            float alpha = place < -BEFORE ? 0 : place < 0 ? 1 + place * 0.65f : 1 - place * 0.2f;
            float focus = i == index ? arrived : i == index - 1 ? 1 - arrived : 0;
            alpha *= Mth.lerp(focus, 0.6f, 1);
            if (alpha < 0.05f) {
                continue;
            }
            String text = line.text();
            float scale = Mth.lerp(focus, 1, CURRENT_SCALE) * Math.min(1, room / (font.width(text) * CURRENT_SCALE));
            graphics.pose().pushMatrix();
            graphics.pose().translate(preview ? LyricSettingsScreen.RIGHT + LEFT : LEFT, top + place * LINE_HEIGHT + (place > 0 ? 9 * Math.min(place, 1) : 0));
            graphics.pose().scale(scale, scale);
            int dim = (int) (alpha * (i == index ? 130 : 200)) << 24 | 0xFFFFFF;
            graphics.text(font, text, 0, 0, dim, true);
            if (i == index) {
                graphics.enableScissor(0, -1, sungWidth(font, line, elapsed), 10);
                graphics.text(font, text, 0, 0, (int) (alpha * 255) << 24 | 0xFFF3C4, false);
                graphics.disableScissor();
                if (GeneralConfig.LYRIC_TRANSLATION.get() && !line.translation().isEmpty()) {
                    graphics.pose().translate(0, 10);
                    graphics.pose().scale(0.7f, 0.7f);
                    graphics.text(font, line.translation(), 0, 0, (int) (alpha * 200) << 24 | 0xD8D8D8, true);
                }
            }
            graphics.pose().popMatrix();
        }
    }

    private static int sungWidth(Font font, LyricTimeline.Line line, long elapsed) {
        float width = 0;
        for (LyricTimeline.Word word : line.words()) {
            if (elapsed < word.startMs()) {
                break;
            }
            float part = Math.clamp((elapsed - word.startMs()) / (float) Math.max(word.endMs() - word.startMs(), 1), 0, 1);
            width += font.width(word.text()) * part;
        }
        return Math.round(width);
    }
}
