package com.github.tartaricacid.netmusic.client.audio;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.api.lyric.LyricTimeline;
import com.github.tartaricacid.netmusic.client.lyric.CoverArt;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import com.github.tartaricacid.netmusic.network.message.MusicStartMessage;
import com.github.tartaricacid.netmusic.network.message.MusicToClientMessage;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 客户端正在听的唱片机。开始和停止都听服务器的；
 * 声音意外断了（重载资源包、换耳机、网络断开）会按原来的时间接回去。只在主线程使用。
 */
public final class SyncedMusicPlayer {
    private static final long RETRY_NANOS = 5_000_000_000L;
    private static final int MAX_FAILURES = 3;
    private static final Map<BlockPos, Track> TRACKS = new HashMap<>();

    /**
     * 旧版服务器没有背景音
     */
    private static final MusicStartMessage.Range OLD_RANGE = new MusicStartMessage.Range(64, 64);
    /**
     * 换歌、拖进度时会断几秒，这段时间先等着，别让旁边那台插进来
     */
    private static final long FOCUS_HOLD_NANOS = 6_000_000_000L;
    /**
     * 另一台要近这么多格才切过去，免得站在中间来回跳
     */
    private static final double FOCUS_MARGIN = 4;
    private static final double PREFER_DISTANCE = 10;
    /**
     * 同一时间只听一台：最近的那台，或者刚打开过界面的那台
     */
    private static @Nullable Track focus;
    private static @Nullable BlockPos focusPos;
    private static long focusLostNanos;
    private static @Nullable BlockPos preferred;
    private static String announced = "";

    /**
     * 正在放的一首歌，给歌词显示用
     */
    public static final class Track {
        final MusicStartMessage message;
        final URL url;
        final ClientLevel level;
        final long startNanos;
        /**
         * 轮不到这台出声时为空，也不下载
         */
        @Nullable NetMusicSound sound;
        long lastTry;
        int failures;
        private final LyricTimeline lyric;

        Track(MusicStartMessage message, URL url, ClientLevel level) {
            this.message = message;
            this.url = url;
            this.level = level;
            this.startNanos = System.nanoTime() - message.elapsedMs() * 1_000_000L;
            this.lyric = parse(message.lyric());
        }

        public int session() {
            return message.session();
        }

        public String songName() {
            return message.songName();
        }

        /**
         * 光晕和卡片的颜色：取自封面，没有封面时每首歌固定一种
         */
        public int color() {
            CoverArt cover = cover();
            return cover != null ? cover.color() : Mth.hsvToRgb((songName().hashCode() & 0xFFFF) / 65536f, 0.45f, 1) & 0xFFFFFF;
        }

        @Nullable
        public CoverArt cover() {
            return CoverArt.get(message.cover());
        }

        public int durationMs() {
            return message.durationMs();
        }

        public LyricTimeline lyric() {
            return lyric;
        }

        public long elapsedMs() {
            return (System.nanoTime() - startNanos) / 1_000_000L;
        }

        double distance() {
            return Minecraft.getInstance().gameRenderer.mainCamera().position().distanceTo(Vec3.atCenterOf(message.pos()));
        }

        public MusicStartMessage.Range range() {
            return message.range();
        }

        /**
         * 近处的范围由玩家自己的衰减曲线定
         */
        boolean isNear() {
            return distance() < SoundCurve.current(message.range()).near();
        }

        void end() {
            if (sound != null) {
                sound.end();
                sound = null;
            }
        }

        void play() {
            lastTry = System.nanoTime();
            sound = new NetMusicSound(message.pos(), url, startNanos, message.range());
            Minecraft.getInstance().getSoundManager().play(sound);
        }

        private static LyricTimeline parse(String json) {
            try {
                return LyricTimeline.parse(json);
            } catch (RuntimeException e) {
                NetMusic.LOGGER.warn("Unreadable lyric: {}", e.toString());
                return LyricTimeline.parse("");
            }
        }
    }

    private SyncedMusicPlayer() {
    }

    public static void init() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> tick());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(SyncedMusicPlayer::clear));
    }

    static boolean isFocused(NetMusicSound sound) {
        return focus != null && focus.sound == sound;
    }

    /**
     * 打开了这台的界面，说明想听它，哪怕旁边还有一台在放
     */
    public static void prefer(BlockPos pos) {
        preferred = pos;
    }

    /**
     * @return 走到近处的、正在听的那首歌；只听得到背景音时为空
     */
    @Nullable
    public static Track nearby() {
        return focus != null && focus.isNear() ? focus : null;
    }

    /**
     * @return 该显示歌词的那首歌。远处的要玩家自己打开，而且真的听得到背景音才算
     */
    @Nullable
    public static Track forLyrics() {
        Track near = nearby();
        if (near != null || focus == null || !GeneralConfig.LYRIC_FAR.get()) {
            return near;
        }
        return focus.sound != null && !focus.sound.isSilent() ? focus : null;
    }

    /**
     * @return 正在听的是这台时，它放的歌
     */
    @Nullable
    public static Track at(BlockPos pos) {
        return focus != null && focus.message.pos().equals(pos) ? focus : null;
    }

    public static void start(MusicToClientMessage old) {
        start(new MusicStartMessage(old.pos(), old.session(), old.url(), old.songName(), old.durationMs(), old.elapsedMs(), old.lyric(), "", OLD_RANGE));
    }

    public static void start(MusicStartMessage message) {
        Minecraft minecraft = Minecraft.getInstance();
        Track old = TRACKS.get(message.pos());
        if (minecraft.level == null || old != null && old.message.session() == message.session() && old.level == minecraft.level) {
            return;
        }
        if (old != null) {
            old.end();
            TRACKS.remove(message.pos());
        }
        URL url;
        try {
            url = URI.create(message.url()).toURL();
        } catch (MalformedURLException | IllegalArgumentException e) {
            NetMusic.LOGGER.warn("Malformed song address");
            return;
        }
        // 出不出声由 tick 决定
        TRACKS.put(message.pos(), new Track(message, url, minecraft.level));
    }

    public static void stop(BlockPos pos, int session) {
        Track track = TRACKS.get(pos);
        if (track != null && track.message.session() == session) {
            track.end();
            TRACKS.remove(pos);
        }
    }

    private static void clear() {
        TRACKS.values().forEach(Track::end);
        TRACKS.clear();
        focus = null;
        focusPos = null;
        preferred = null;
        announced = "";
    }

    private static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        TRACKS.values().removeIf(track -> {
            boolean over = track.level != minecraft.level || track.elapsedMs() > track.message.durationMs() + 500L;
            if (over) {
                track.end();
            }
            return over;
        });
        chooseFocus();
        for (Iterator<Track> iterator = TRACKS.values().iterator(); iterator.hasNext(); ) {
            Track track = iterator.next();
            if (track != focus) {
                // 先淡出，听不见了再断开
                if (track.sound != null && track.sound.isSilent()) {
                    track.end();
                }
                continue;
            }
            if (track.sound == null) {
                track.play();
                continue;
            }
            boolean waited = System.nanoTime() - track.lastTry > RETRY_NANOS;
            boolean nearEnd = track.elapsedMs() > track.message.durationMs() - 5000L;
            if (!waited || nearEnd || !track.sound.failed && minecraft.getSoundManager().isActive(track.sound)) {
                continue;
            }
            if (track.sound.failed && ++track.failures >= MAX_FAILURES) {
                minecraft.gui.hud.setOverlayMessage(Component.translatable("message.netmusic.music_player.play_error"), false);
                track.end();
                iterator.remove();
                focus = null;
                continue;
            }
            track.end();
            track.play();
        }
    }

    private static void chooseFocus() {
        Track chosen = focusPos == null ? null : TRACKS.get(focusPos);
        Track wanted = preferred == null ? null : TRACKS.get(preferred);
        if (wanted != null) {
            preferred = null;
            if (wanted.distance() < PREFER_DISTANCE) {
                chosen = wanted;
            }
        }
        if (chosen != null) {
            focusLostNanos = 0;
        } else if (focusPos != null) {
            long now = System.nanoTime();
            if (focusLostNanos == 0) {
                focusLostNanos = now;
            }
            if (now - focusLostNanos < FOCUS_HOLD_NANOS) {
                focus = null;
                return;
            }
        }
        Track nearest = TRACKS.values().stream().min(Comparator.comparingDouble(Track::distance)).orElse(null);
        if (nearest != null && (chosen == null || wanted != chosen && nearest.distance() + FOCUS_MARGIN < chosen.distance())) {
            chosen = nearest;
        }
        focus = chosen;
        focusPos = chosen == null ? null : chosen.message.pos();
        focusLostNanos = 0;
        announce();
    }

    /**
     * 换歌或走到另一台旁边时，提示一次歌名。背景音和拖进度不提示
     */
    private static void announce() {
        if (focus != null && focus.isNear() && !GeneralConfig.SONG_CARD.get() && !announced.equals(focusPos + focus.songName())) {
            announced = focusPos + focus.songName();
            Minecraft.getInstance().gui.hud.setNowPlaying(Component.literal(focus.songName()));
        }
    }
}
