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

/**
 * 刻录机的回答：搜索结果，或者一句提示
 */
public record BurnerReplyMessage(String tipKey, List<ItemMusicCD.SongInfo> songs) implements CustomPacketPayload {
    public static final Type<BurnerReplyMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "burner_reply"));
    public static final StreamCodec<ByteBuf, BurnerReplyMessage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, BurnerReplyMessage::tipKey,
            ByteBufCodecs.collection(ArrayList::new, ItemMusicCD.SongInfo.STREAM_CODEC, 64), BurnerReplyMessage::songs,
            BurnerReplyMessage::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
