package com.github.tartaricacid.netmusic.tileentity;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import com.github.tartaricacid.netmusic.network.NetworkHandler;
import com.github.tartaricacid.netmusic.network.message.MusicStartMessage;
import com.github.tartaricacid.netmusic.network.message.MusicStopMessage;
import com.github.tartaricacid.netmusic.network.message.MusicToClientMessage;
import com.github.tartaricacid.netmusic.server.MusicService;
import com.github.tartaricacid.netmusic.init.InitTickets;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 服务器上的一次播放。以服务器的时钟为准，每个听众收到的都是“现在放到第几毫秒”，
 * 所以先来后到的人听到的是同一个位置。
 */
final class PlaySession {
    /**
     * 开头留给各客户端缓冲的时间，到点一起出声
     */
    private static final int LEAD_MS = 2000;
    /**
     * 平台给的播放地址大约 20 分钟失效，超过这个时间再有人加入就换新的
     */
    private static final long URL_LIFETIME_MS = 12 * 60 * 1000;
    /**
     * 离开范围要多走几格才停，免得在边界上反复开关
     */
    private static final int LEAVE_MARGIN = 12;
    /**
     * 拖进度或接着放时往前让一点，各客户端下载好的时候正好到位
     */
    private static final int SEEK_LEAD_MS = 1000;
    private static final AtomicInteger IDS = new AtomicInteger((int) System.nanoTime());

    private int id;
    private final BlockPos pos;
    private final String songUrl;
    private final String songName;
    private final int durationMs;
    private long startNanos;
    private final Set<ServerPlayer> listeners = Collections.newSetFromMap(new IdentityHashMap<>());
    private MusicService.Playable playable;
    private long resolvedNanos = System.nanoTime();
    private boolean refreshing;

    PlaySession(BlockPos pos, String songUrl, String songName, int seconds, MusicService.Playable playable, long fromMs) {
        this.pos = pos;
        this.songUrl = songUrl;
        this.songName = songName;
        this.durationMs = (int) Math.min(Math.max(seconds, 1) * 1000L, Integer.MAX_VALUE / 2);
        this.playable = playable;
        startAt(fromMs);
    }

    private void startAt(long ms) {
        id = IDS.incrementAndGet();
        long lead = ms > 0 ? SEEK_LEAD_MS : LEAD_MS;
        startNanos = System.nanoTime() + (lead - ms) * 1_000_000L;
    }

    /**
     * 跳到某一处。换一个新编号重新通知所有听众，大家一起跳
     */
    void seek(long ms, ServerLevel level) {
        startAt(ms);
        listeners.clear();
        updateListeners(level);
    }

    long positionMs() {
        return Math.clamp(elapsedMs(), 0, durationMs);
    }

    long elapsedMs() {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    boolean finished() {
        return elapsedMs() > durationMs + 1000;
    }

    /**
     * 新进范围的人补发当前进度，走远的人停掉
     */
    void updateListeners(ServerLevel level) {
        Vec3 center = Vec3.atCenterOf(pos);
        listeners.removeIf(player -> {
            if (player.hasDisconnected() || player.isRemoved() || player.level() != level) {
                return true;
            }
            if (!within(player, center, LEAVE_MARGIN)) {
                NetworkHandler.sendToClientPlayer(new MusicStopMessage(pos, id), player);
                return true;
            }
            return false;
        });
        if (elapsedMs() >= durationMs) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (listeners.contains(player) || !within(player, center, 0)) {
                continue;
            }
            if (System.nanoTime() - resolvedNanos > URL_LIFETIME_MS * 1_000_000L) {
                refresh(level);
                return;
            }
            send(player);
            listeners.add(player);
        }
    }

    private static boolean modern(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, MusicStartMessage.TYPE);
    }

    /**
     * 旧版客户端没有背景音，走出近处就停
     */
    private static boolean within(ServerPlayer player, Vec3 center, int margin) {
        double range = GeneralConfig.MUSIC_PLAYER_RANGE.get();
        if (modern(player)) {
            int background = GeneralConfig.MUSIC_BACKGROUND_RANGE.get();
            if (background == 0) {
                return true;
            }
            range = Math.max(range, background);
        }
        range += margin;
        return player.position().distanceToSqr(center) <= range * range;
    }

    private void send(ServerPlayer player) {
        // 消息在路上也要时间，补上单程延迟
        int elapsed = (int) (elapsedMs() + Math.clamp(player.connection.latency() / 2, 0, 1000));
        if (modern(player)) {
            NetworkHandler.sendToClientPlayer(new MusicStartMessage(pos, id, playable.url(), songName, durationMs, elapsed, playable.lyric(), playable.cover(),
                    new MusicStartMessage.Range(GeneralConfig.MUSIC_PLAYER_RANGE.get(), GeneralConfig.MUSIC_BACKGROUND_RANGE.get())), player);
        } else {
            NetworkHandler.sendToClientPlayer(new MusicToClientMessage(pos, id, playable.url(), songName, durationMs, elapsed, playable.simpleLyric()), player);
        }
    }

    /**
     * 还有人在远处听，就别让唱片机所在的区块卸载。票据到期自动失效，停播后不用管
     */
    void keepLoaded(ServerLevel level) {
        if (!listeners.isEmpty()) {
            level.getChunkSource().addTicketWithRadius(InitTickets.PLAYING, ChunkPos.containing(pos), 1);
        }
    }

    private void refresh(ServerLevel level) {
        if (refreshing) {
            return;
        }
        refreshing = true;
        MusicService.resolve(songUrl).whenCompleteAsync((fresh, error) -> {
            refreshing = false;
            // 换不到新地址也过一会儿再试，不要每半秒问一次
            resolvedNanos = System.nanoTime();
            if (error == null) {
                playable = fresh;
            } else {
                NetMusic.LOGGER.warn("Could not renew a song address: {}", MusicService.reason(error));
            }
        }, level.getServer());
    }

    void stop() {
        for (ServerPlayer player : listeners) {
            if (!player.hasDisconnected()) {
                NetworkHandler.sendToClientPlayer(new MusicStopMessage(pos, id), player);
            }
        }
        listeners.clear();
    }
}
