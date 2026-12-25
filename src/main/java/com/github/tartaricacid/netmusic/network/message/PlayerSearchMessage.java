package com.github.tartaricacid.netmusic.network.message;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo;
import com.github.tartaricacid.netmusic.network.NetworkHandler;
import com.github.tartaricacid.netmusic.server.MusicService;
import com.github.tartaricacid.netmusic.server.Provider;
import com.github.tartaricacid.netmusic.tileentity.TileEntityMusicPlayer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 给唱片机的歌单找歌：链接直接加进去，其他文字当歌名搜索
 */
public record PlayerSearchMessage(BlockPos pos, String provider, String text) implements CustomPacketPayload {
    private static final long INTERVAL_NANOS = 700_000_000L;
    private static final Map<ServerPlayer, Long> LAST = new WeakHashMap<>();
    /**
     * 玩家只回传“要第几首”，歌曲信息用服务器自己查到的
     */
    private static final Map<ServerPlayer, List<SongInfo>> RESULTS = new WeakHashMap<>();

    public static final Type<PlayerSearchMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "player_search"));
    public static final StreamCodec<ByteBuf, PlayerSearchMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, PlayerSearchMessage::pos,
            ByteBufCodecs.stringUtf8(8), PlayerSearchMessage::provider,
            ByteBufCodecs.stringUtf8(BurnerQueryMessage.MAX_TEXT), PlayerSearchMessage::text,
            PlayerSearchMessage::new);

    // 网络消息在主线程处理，两个表不用加锁
    public static void handle(PlayerSearchMessage message, ServerPlayNetworking.Context context) {
        ServerPlayer player = context.player();
        Provider provider = Provider.byId(message.provider);
        if (provider == null || message.text.isBlank() || TileEntityMusicPlayer.viewedBy(player, message.pos) == null) {
            return;
        }
        long now = System.nanoTime();
        Long last = LAST.get(player);
        if (last != null && now - last < INTERVAL_NANOS) {
            reply(player, "message.netmusic.server.too_fast", List.of());
            return;
        }
        LAST.put(player, now);
        TileEntityMusicPlayer viewed = TileEntityMusicPlayer.viewedBy(player, message.pos);
        MusicService.findOrImport(provider, message.text, viewed.songUrls(), viewed.room()).whenCompleteAsync((found, error) -> {
            TileEntityMusicPlayer target = TileEntityMusicPlayer.viewedBy(player, message.pos);
            if (player.hasDisconnected() || target == null) {
                return;
            }
            if (error != null) {
                reply(player, MusicService.reason(error), List.of());
            } else if (found.playlist()) {
                int added = target.addSongs(found.songs(), player);
                int skipped = found.skipped() + (target.room() > 0 ? found.songs().size() - added : 0);
                String tip = target.room() == 0 && found.left() + found.songs().size() - added > 0 ? "imported_full" : skipped > 0 ? "imported_some" : "imported";
                NetworkHandler.sendToClientPlayer(new PlayerSearchReplyMessage("gui.netmusic.player." + tip, List.of(added, skipped), List.of()), player);
            } else if (found.songs().size() > 1) {
                reply(player, "", found.songs());
            } else {
                reply(player, target.addSong(found.songs().getFirst(), player), List.of());
            }
        }, context.server());
    }

    public static void reply(ServerPlayer player, String tip, List<SongInfo> songs) {
        if (!songs.isEmpty()) {
            RESULTS.put(player, songs);
        }
        NetworkHandler.sendToClientPlayer(new PlayerSearchReplyMessage(tip, List.of(), songs), player);
    }

    public static List<SongInfo> results(ServerPlayer player) {
        return RESULTS.getOrDefault(player, List.of());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
