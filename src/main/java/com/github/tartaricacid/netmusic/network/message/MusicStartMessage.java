package com.github.tartaricacid.netmusic.network.message;

import com.github.tartaricacid.netmusic.NetMusic;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 开始（或中途加入、拖动进度后）播放。旧版客户端收不了这个，给它们发 MusicToClientMessage
 *
 * @param session         这一次播放的编号，同一编号重复收到时忽略
 * @param cover           专辑封面的地址，没有则为空
 * @param elapsedMs       服务器此刻放到第几毫秒；负数表示还有多久开始
 */
public record MusicStartMessage(BlockPos pos, int session, String url, String songName, int durationMs, int elapsedMs, String lyric, String cover, Range range) implements CustomPacketPayload {
    public static final int MAX_LYRIC = 200_000;

    /**
     * @param near       走出多远完全变成背景音
     * @param background 背景音能传多远，0 表示整个维度
     */
    public record Range(int near, int background) {
        static final StreamCodec<ByteBuf, Range> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Range::near,
                ByteBufCodecs.VAR_INT, Range::background,
                Range::new);
    }

    public static final Type<MusicStartMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "music_start"));
    public static final StreamCodec<ByteBuf, MusicStartMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, MusicStartMessage::pos,
            ByteBufCodecs.INT, MusicStartMessage::session,
            ByteBufCodecs.STRING_UTF8, MusicStartMessage::url,
            ByteBufCodecs.STRING_UTF8, MusicStartMessage::songName,
            ByteBufCodecs.VAR_INT, MusicStartMessage::durationMs,
            ByteBufCodecs.INT, MusicStartMessage::elapsedMs,
            ByteBufCodecs.stringUtf8(MAX_LYRIC), MusicStartMessage::lyric,
            ByteBufCodecs.STRING_UTF8, MusicStartMessage::cover,
            Range.STREAM_CODEC, MusicStartMessage::range,
            MusicStartMessage::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
