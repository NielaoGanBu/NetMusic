package com.github.tartaricacid.netmusic.config;

import com.github.tartaricacid.netmusic.NetMusic;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;

/**
 * config/netmusic.json
 */
public class GeneralConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final List<ConfigValue<?>> VALUES = new ArrayList<>();

    public static final ConfigValue<Boolean> ENABLE_STEREO = bool("EnableStereo", true,
            "立体声开关。关掉后走近唱片机也是单声道");
    public static final ConfigValue<Proxy.Type> PROXY_TYPE = add(new ConfigValue<>("ProxyType", Proxy.Type.DIRECT,
            "代理类型：DIRECT / HTTP / SOCKS",
            e -> Proxy.Type.valueOf(e.getAsString().toUpperCase(Locale.ROOT)), UnaryOperator.identity()));
    public static final ConfigValue<String> PROXY_ADDRESS = text("ProxyAddress", "", "代理地址，例如 127.0.0.1:1080，留空不用代理");
    public static final ConfigValue<Boolean> ENABLE_PLAYER_LYRICS = bool("EnablePlayerLyrics", true, "唱片机上方显示歌词");
    public static final ConfigValue<Boolean> ENABLE_MAID_LYRICS = bool("EnableMaidLyrics", true, "女仆头顶显示歌词");
    public static final ConfigValue<String> ORIGINAL_PLAYER_LYRICS_COLOR = text("OriginalPlayerLyricsColor", "#FFAAAAAA", "原文歌词颜色 #ARGB");
    public static final ConfigValue<String> TRANSLATED_PLAYER_LYRICS_COLOR = text("TranslatedPlayerLyricsColor", "#FFFFFFFF", "翻译歌词颜色 #ARGB");
    public static final ConfigValue<String> ORIGINAL_MAID_LYRICS_COLOR = text("OriginalMaidLyricsColor", "#FFAAAAAA", "女仆原文歌词颜色 #ARGB");
    public static final ConfigValue<String> TRANSLATED_MAID_LYRICS_COLOR = text("TranslatedMaidLyricsColor", "#FF000000", "女仆翻译歌词颜色 #ARGB");
    public static final ConfigValue<Integer> BIG_MEGAPHONE_MAX_RANGE = integer("BigMegaphoneMaxRange", 96, 1, 256, "大喇叭最大广播范围");
    public static final ConfigValue<Integer> BIG_MEGAPHONE_SCAN_INTERVAL = integer("BigMegaphoneScanInterval", 200, 1, 1200, "大喇叭检查听众的间隔（刻）");
    public static final ConfigValue<Integer> BIG_MEGAPHONE_CLIENT_ACTIVE_LIMIT = integer("BigMegaphoneClientActiveLimit", 3, 1, 16, "客户端同时播放的大喇叭数量上限");
    public static final ConfigValue<Integer> MUSIC_PLAYER_RANGE = integer("MusicPlayerRange", 64, 16, 256, "服务端：唱片机近处的范围（格）。走到边上时立体声完全变成背景音");
    public static final ConfigValue<Integer> MUSIC_BACKGROUND_RANGE = integer("MusicBackgroundRange", 512, 0, 30_000_000, "服务端：背景音能传多远（格），0 表示整个维度");
    public static final ConfigValue<Boolean> BACKGROUND_MUSIC = bool("BackgroundMusic", true, "离唱片机很远时放背景音");
    public static final ConfigValue<Integer> MUSIC_VOLUME = integer("MusicVolume", -1, -1, 100, "网络音乐机的音量（%），-1 表示还没调过，跟原版唱片机音量一样");
    public static final ConfigValue<String> MUSIC_CURVE = text("MusicCurve", "", "声音怎么随距离变小：“格数:音量%”按远近排好，用空格隔开，例如 0:100 20:70 64:20。最后一个点是变成背景音的距离和背景音量。留空用默认");
    public static final ConfigValue<Integer> MUSIC_DIRECTION = integer("MusicDirection", 60, 0, 100, "网络音乐机的方向感（%）：侧对着它时两只耳朵差多少，0 没有方向");
    public static final ConfigValue<String> LYRIC_STYLE = text("LyricStyle", "float", "歌词样式：float 悬浮 / side 屏幕侧边 / block 唱片机上方 / off 不显示");

    public static final ConfigValue<Boolean> SONG_CARD = bool("SongCard", true, "唱片机附近显示歌曲卡片（封面、歌名、进度）");

    public static final ConfigValue<Boolean> LYRIC_TRANSLATION = bool("LyricTranslation", true, "显示歌词翻译");
    public static final ConfigValue<Boolean> LYRIC_FAR = bool("LyricFar", false, "离唱片机很远、只听得到背景音时也显示歌词");
    public static final ConfigValue<String> LYRIC_EFFECT = text("LyricEffect", "pop",
            "悬浮歌词的效果：pop 弹出 / fly 飞入 / drop 掉落 / slam 砸下 / flip 翻转 / spin 旋入 / wave 波浪 / glitch 故障 / type 打字机 / fade 淡入 / 6dof 六自由度立体 / random 每句换一种");
    public static final ConfigValue<Integer> LYRIC_SPEED = integer("LyricSpeed", 100, 30, 200, "悬浮歌词：效果的速度（%）");
    public static final ConfigValue<Integer> LYRIC_X = integer("LyricX", 0, -40, 40, "悬浮歌词：左右位置（度），正数偏右");
    public static final ConfigValue<Integer> LYRIC_Y = integer("LyricY", 0, -25, 20, "悬浮歌词：高低位置（度），正数偏高");
    public static final ConfigValue<Integer> LYRIC_SCATTER = integer("LyricScatter", 50, 0, 100, "悬浮歌词：每句的位置随机错开多少（%），0 固定在一个地方");
    public static final ConfigValue<Boolean> LYRIC_PIN = bool("LyricPin", false, "悬浮歌词：跟着视角走，不停在世界里");
    public static final ConfigValue<Boolean> LYRIC_GROUND = bool("LyricGround", false, "悬浮歌词：定在附近地面的上方，不跟人动，看不见了才换地方");
    public static final ConfigValue<Integer> LYRIC_HEIGHT = integer("LyricGroundHeight", 20, 0, 50, "定在原地的歌词：离地多高（十分之一格），0 贴着地");
    public static final ConfigValue<Integer> LYRIC_THICK = integer("LyricThick", 100, 20, 300, "定在原地的歌词：字有多厚（%）");
    public static final ConfigValue<Integer> LYRIC_SIZE = integer("LyricSize", 100, 30, 300, "悬浮歌词：字的大小（%）");
    public static final ConfigValue<Integer> LYRIC_DISTANCE = integer("LyricDistance", 10, 5, 20, "悬浮歌词：离眼睛多远（格）");
    public static final ConfigValue<Integer> LYRIC_GLOW = integer("LyricGlow", 100, 0, 200, "悬浮歌词：发光强度（%），0 不发光");
    public static final ConfigValue<Integer> LYRIC_WIGGLE = integer("LyricWiggle", 100, 0, 200, "悬浮歌词：抖动幅度（%），0 不抖");
    public static final ConfigValue<String> LYRIC_COLOR = text("LyricColor", "cover", "悬浮歌词：发光颜色，cover 跟着封面走，或者写 #RRGGBB");

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve(NetMusic.MOD_ID + ".json");
    }

    public static void init() {
        Path file = file();
        if (Files.isRegularFile(file)) {
            try {
                JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                // 旧版只有弹出的开关
                if (!json.has("LyricEffect") && json.has("LyricPop") && !json.get("LyricPop").getAsBoolean()) {
                    LYRIC_EFFECT.set("fade");
                }
                // 以前叫 LyricHeight，默认 11，太矮了。自己调过的才留着
                if (json.has("LyricHeight") && json.get("LyricHeight").getAsInt() != 11) {
                    LYRIC_HEIGHT.set(json.get("LyricHeight").getAsInt());
                }
                for (ConfigValue<?> value : VALUES) {
                    JsonElement element = json.get(value.key);
                    if (element != null) {
                        value.read(element);
                    }
                }
            } catch (IOException | RuntimeException e) {
                // 文件写坏了就用默认值，不覆盖原文件，方便改回来
                NetMusic.LOGGER.error("Failed to read {}, using defaults", file, e);
                return;
            }
        }
        save();
    }

    public static synchronized void save() {
        JsonObject json = new JsonObject();
        for (ConfigValue<?> value : VALUES) {
            json.addProperty("_" + value.key, value.comment);
            json.add(value.key, value.write());
        }
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(json));
        } catch (IOException e) {
            NetMusic.LOGGER.error("Failed to save config", e);
        }
    }

    private static <T> ConfigValue<T> add(ConfigValue<T> value) {
        VALUES.add(value);
        return value;
    }

    private static ConfigValue<Boolean> bool(String key, boolean def, String comment) {
        return add(new ConfigValue<>(key, def, comment, JsonElement::getAsBoolean, UnaryOperator.identity()));
    }

    private static ConfigValue<String> text(String key, String def, String comment) {
        return add(new ConfigValue<>(key, def, comment, JsonElement::getAsString, UnaryOperator.identity()));
    }

    private static ConfigValue<Integer> integer(String key, int def, int min, int max, String comment) {
        return add(new ConfigValue<>(key, def, comment, JsonElement::getAsInt, v -> Math.clamp(v, min, max)));
    }
}
