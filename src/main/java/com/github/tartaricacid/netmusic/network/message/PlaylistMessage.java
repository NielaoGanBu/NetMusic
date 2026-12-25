package com.github.tartaricacid.netmusic.network.message;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.github.tartaricacid.netmusic.tileentity.Playlist;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * 唱片机的歌单，发给正开着界面的人
 *
 * @param open 顺便打开界面
 */
public record PlaylistMessage(BlockPos pos, boolean open, List<Playlist.Entry> entries) implements CustomPacketPayload {
    public static final Type<PlaylistMessage> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "playlist"));
    private static final StreamCodec<ByteBuf, Playlist.Entry> ENTRY_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Playlist.Entry::id,
            ItemMusicCD.SongInfo.STREAM_CODEC, Playlist.Entry::song,
            Playlist.Entry::new);
    public static final StreamCodec<ByteBuf, PlaylistMessage> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, PlaylistMessage::pos,
            ByteBufCodecs.BOOL, PlaylistMessage::open,
            ByteBufCodecs.collection(ArrayList::new, ENTRY_CODEC, Playlist.MAX_SONGS), PlaylistMessage::entries,
            PlaylistMessage::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
