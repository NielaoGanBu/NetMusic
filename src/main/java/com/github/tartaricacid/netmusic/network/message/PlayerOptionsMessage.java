package com.github.tartaricacid.netmusic.network.message;

import com.github.tartaricacid.netmusic.NetMusic;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 唱片机自己的开关。单独发一条，不改 {@link PlayerStateMessage}，新旧版本混着用也能连
 *
 * @param keepLoaded 放歌时让所在区块一直加载
 */
public record PlayerOptionsMessage(BlockPos pos, boolean keepLoaded) implements CustomPacketPayload {
    public static final Type<PlayerOptionsMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "player_options"));
    public static final StreamCodec<ByteBuf, PlayerOptionsMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, PlayerOptionsMessage::pos,
            ByteBufCodecs.BOOL, PlayerOptionsMessage::keepLoaded,
            PlayerOptionsMessage::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
