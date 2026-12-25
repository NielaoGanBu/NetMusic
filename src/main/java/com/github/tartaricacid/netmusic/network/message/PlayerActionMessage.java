package com.github.tartaricacid.netmusic.network.message;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.tileentity.TileEntityMusicPlayer;
import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 在唱片机界面上点了什么
 *
 * @param value 歌曲编号、毫秒数、搜索结果里的第几首或开关（1 开 0 关），看 action
 */
public record PlayerActionMessage(BlockPos pos, int action, int value) implements CustomPacketPayload {
    public enum Action {
        CLOSE, TOGGLE, NEXT, PREVIOUS, MODE, SEEK, PLAY, REMOVE, MOVE_UP, MOVE_DOWN, ADD, CLEAR, KEEP_LOADED
    }

    public static final Type<PlayerActionMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "player_action"));
    public static final StreamCodec<ByteBuf, PlayerActionMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, PlayerActionMessage::pos,
            ByteBufCodecs.VAR_INT, PlayerActionMessage::action,
            ByteBufCodecs.VAR_INT, PlayerActionMessage::value,
            PlayerActionMessage::new);

    public PlayerActionMessage(BlockPos pos, Action action, int value) {
        this(pos, action.ordinal(), value);
    }

    public static void handle(PlayerActionMessage message, ServerPlayNetworking.Context context) {
        TileEntityMusicPlayer player = TileEntityMusicPlayer.viewedBy(context.player(), message.pos);
        if (player != null && message.action >= 0 && message.action < Action.values().length) {
            player.onAction(context.player(), Action.values()[message.action], message.value);
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
