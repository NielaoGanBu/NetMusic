package com.github.tartaricacid.netmusic.network.message;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * 往歌单加歌时的搜索结果，或者一句提示
 *
 * @param numbers 填进提示里的数字
 */
public record PlayerSearchReplyMessage(String tipKey, List<Integer> numbers, List<ItemMusicCD.SongInfo> songs) implements CustomPacketPayload {
    public static final Type<PlayerSearchReplyMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "player_search_reply"));
    public static final StreamCodec<ByteBuf, PlayerSearchReplyMessage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, PlayerSearchReplyMessage::tipKey,
            ByteBufCodecs.collection(ArrayList::new, ByteBufCodecs.VAR_INT, 4), PlayerSearchReplyMessage::numbers,
            ByteBufCodecs.collection(ArrayList::new, ItemMusicCD.SongInfo.STREAM_CODEC, 64), PlayerSearchReplyMessage::songs,
            PlayerSearchReplyMessage::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
