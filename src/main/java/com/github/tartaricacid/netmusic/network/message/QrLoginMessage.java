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
 * 登录二维码和扫码状态。只有二维码和状态，不含账号信息。size 为 0 时只更新状态
 */
public record QrLoginMessage(String provider, String state, int size, byte[] bits) implements CustomPacketPayload {
    public static final Type<QrLoginMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "qr_login"));
    public static final StreamCodec<ByteBuf, QrLoginMessage> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, QrLoginMessage::provider,
            ByteBufCodecs.STRING_UTF8, QrLoginMessage::state,
            ByteBufCodecs.VAR_INT, QrLoginMessage::size,
            ByteBufCodecs.byteArray(4096), QrLoginMessage::bits,
            QrLoginMessage::new);

    public QrLogin.Code code() {
        return new QrLogin.Code(size, bits);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
