package com.github.tartaricacid.netmusic.client.lyric;

import com.github.tartaricacid.netmusic.config.GeneralConfig;

/**
 * 歌词显示在哪。每个玩家自己选
 */
public enum LyricStyle {
    FLOAT("float"), SIDE("side"), BLOCK("block"), OFF("off");

    public final String id;

    LyricStyle(String id) {
        this.id = id;
    }

    public static LyricStyle current() {
        for (LyricStyle style : values()) {
            if (style.id.equalsIgnoreCase(GeneralConfig.LYRIC_STYLE.get())) {
                return style;
            }
        }
        return FLOAT;
    }

    /**
     * @return 玩家自己选的发光颜色；跟着封面走时为 -1
     */
    public static int chosenColor() {
        String text = GeneralConfig.LYRIC_COLOR.get();
        try {
            return text.matches("#[0-9a-fA-F]{6}") ? Integer.parseInt(text.substring(1), 16) : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static void cycle() {
        GeneralConfig.LYRIC_STYLE.set(values()[(current().ordinal() + 1) % values().length].id);
        GeneralConfig.save();
    }
}
