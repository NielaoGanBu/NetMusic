package com.github.tartaricacid.netmusic.client.init;

import com.github.tartaricacid.netmusic.network.message.*;
import com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer;
import com.github.tartaricacid.netmusic.client.gui.CDBurnerMenuScreen;
import com.github.tartaricacid.netmusic.client.gui.MusicPlayerScreen;
import com.github.tartaricacid.netmusic.client.gui.QrLoginScreen;
import com.github.tartaricacid.netmusic.network.client.BigMegaphoneStartMessageClient;
import com.github.tartaricacid.netmusic.network.client.BigMegaphoneStopMessageClient;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public class ClientReceiverRegistry {
    public static void register() {
        registerReceiver(MusicToClientMessage.TYPE, (message, context) -> SyncedMusicPlayer.start(message));
        registerReceiver(MusicStartMessage.TYPE, (message, context) -> SyncedMusicPlayer.start(message));
        registerReceiver(PlaylistMessage.TYPE, (message, context) -> MusicPlayerScreen.onList(message));
        registerReceiver(PlayerOptionsMessage.TYPE, (message, context) -> MusicPlayerScreen.onOptions(message));
        registerReceiver(PlayerStateMessage.TYPE, (message, context) -> MusicPlayerScreen.onState(message));
        registerReceiver(PlayerSearchReplyMessage.TYPE, (message, context) -> MusicPlayerScreen.onSearch(message));
        registerReceiver(MusicStopMessage.TYPE, (message, context) -> SyncedMusicPlayer.stop(message.pos(), message.session()));
        registerReceiver(BurnerReplyMessage.TYPE, (message, context) -> CDBurnerMenuScreen.onReply(message));
        registerReceiver(QrLoginMessage.TYPE, (message, context) -> QrLoginScreen.onMessage(message));
        registerReceiver(GetMusicListMessage.TYPE, GetMusicListMessage::handle);
        registerReceiver(BigMegaphoneStartMessage.TYPE, BigMegaphoneStartMessageClient::handle);
        registerReceiver(BigMegaphoneStopMessage.TYPE, BigMegaphoneStopMessageClient::handle);
    }

    public static <T extends CustomPacketPayload> void registerReceiver(CustomPacketPayload.Type<T> type, ClientPlayNetworking.PlayPayloadHandler<T> handler) {
        ClientPlayNetworking.registerGlobalReceiver(type, handler);
    }
}
