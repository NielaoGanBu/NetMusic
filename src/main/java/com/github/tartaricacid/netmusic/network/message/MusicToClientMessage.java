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
 * 开始（或中途加入）播放
 *
 * @param session   这一次播放的编号，同一编号重复收到时忽略
 * @param elapsedMs 服务器此刻放到第几毫秒；负数表示还有多久开始
 */
public record MusicToClientMessage(BlockPos pos, int session, String url, String songName, int durationMs,
                                   int elapsedMs, String lyric) implements CustomPacketPayload {
    public static final Type<MusicToClientMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "music_to_client"));
    public static final StreamCodec<ByteBuf, MusicToClientMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, MusicToClientMessage::pos,
            ByteBufCodecs.INT, MusicToClientMessage::session,
            ByteBufCodecs.STRING_UTF8, MusicToClientMessage::url,
            ByteBufCodecs.STRING_UTF8, MusicToClientMessage::songName,
            ByteBufCodecs.INT, MusicToClientMessage::durationMs,
            ByteBufCodecs.INT, MusicToClientMessage::elapsedMs,
            ByteBufCodecs.STRING_UTF8, MusicToClientMessage::lyric,
            MusicToClientMessage::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
