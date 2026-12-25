package com.github.tartaricacid.netmusic.network.message;

import com.github.tartaricacid.netmusic.NetMusic;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 唱片机现在放到哪了，发给正开着界面的人
 *
 * @param current 当前歌曲的编号，0 表示没有
 * @param loading 正在向音乐平台要播放地址
 */
public record PlayerStateMessage(BlockPos pos, int current, String mode, boolean playing, boolean loading, int durationMs, int elapsedMs) implements CustomPacketPayload {
    public static final Type<PlayerStateMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "player_state"));
    public static final StreamCodec<ByteBuf, PlayerStateMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, PlayerStateMessage::pos,
            ByteBufCodecs.VAR_INT, PlayerStateMessage::current,
            ByteBufCodecs.stringUtf8(16), PlayerStateMessage::mode,
            ByteBufCodecs.BOOL, PlayerStateMessage::playing,
            ByteBufCodecs.BOOL, PlayerStateMessage::loading,
            ByteBufCodecs.VAR_INT, PlayerStateMessage::durationMs,
            ByteBufCodecs.INT, PlayerStateMessage::elapsedMs,
            PlayerStateMessage::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
