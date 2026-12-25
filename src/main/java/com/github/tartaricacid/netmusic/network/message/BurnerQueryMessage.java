package com.github.tartaricacid.netmusic.network.message;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.github.tartaricacid.netmusic.server.QrLogin;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

import com.github.tartaricacid.netmusic.inventory.CDBurnerMenu;
import com.github.tartaricacid.netmusic.network.NetworkHandler;
import com.github.tartaricacid.netmusic.server.MusicService;
import com.github.tartaricacid.netmusic.server.Provider;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * 刻录机的请求：链接、编号直接刻录，其他文字当歌名搜索。都由服务器去查，玩家不用能连上音乐平台的接口
 */
public record BurnerQueryMessage(String provider, String text, boolean readOnly) implements CustomPacketPayload {
    public static final int MAX_TEXT = 256;
    private static final long INTERVAL_NANOS = 700_000_000L;
    private static final Map<ServerPlayer, Long> LAST = new WeakHashMap<>();

    public static final Type<BurnerQueryMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "burner_query"));
    public static final StreamCodec<ByteBuf, BurnerQueryMessage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(8), BurnerQueryMessage::provider,
            ByteBufCodecs.stringUtf8(MAX_TEXT), BurnerQueryMessage::text,
            ByteBufCodecs.BOOL, BurnerQueryMessage::readOnly,
            BurnerQueryMessage::new);

    // 网络消息在主线程处理，LAST 不用加锁
    public static void handle(BurnerQueryMessage message, ServerPlayNetworking.Context context) {
        ServerPlayer player = context.player();
        Provider provider = Provider.byId(message.provider);
        if (provider == null || message.text.isBlank() || !(player.containerMenu instanceof CDBurnerMenu menu)) {
            return;
        }
        String problem = checkDisc(menu);
        long now = System.nanoTime();
        Long last = LAST.get(player);
        if (problem == null && last != null && now - last < INTERVAL_NANOS) {
            problem = "message.netmusic.server.too_fast";
        }
        if (problem != null) {
            reply(player, problem, List.of());
            return;
        }
        LAST.put(player, now);
        MusicService.find(provider, message.text).whenCompleteAsync((songs, error) -> {
            // 查的时候玩家可能已经关掉界面，或者把唱片拿走了
            if (player.hasDisconnected() || player.containerMenu != menu) {
                return;
            }
            if (error != null) {
                reply(player, MusicService.reason(error), List.of());
            } else if (songs.size() > 1) {
                reply(player, "", songs);
            } else {
                String changed = checkDisc(menu);
                if (changed == null) {
                    ItemMusicCD.SongInfo song = songs.getFirst();
                    song.readOnly = message.readOnly;
                    menu.setSongInfo(song);
                }
                reply(player, changed == null ? "gui.netmusic.cd_burner.done" : changed, List.of());
            }
        }, context.server());
    }

    private static String checkDisc(CDBurnerMenu menu) {
        ItemStack disc = menu.getInput().getItem();
        if (disc.isEmpty()) {
            return "gui.netmusic.cd_burner.cd_is_empty";
        }
        ItemMusicCD.SongInfo old = ItemMusicCD.getSongInfo(disc);
        if (old != null && old.readOnly) {
            return "gui.netmusic.cd_burner.cd_read_only";
        }
        return menu.hasOutput() ? "gui.netmusic.cd_burner.take_output" : null;
    }

    private static void reply(ServerPlayer player, String tip, List<ItemMusicCD.SongInfo> songs) {
        NetworkHandler.sendToClientPlayer(new BurnerReplyMessage(tip, songs), player);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
