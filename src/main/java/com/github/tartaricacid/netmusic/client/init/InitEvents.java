package com.github.tartaricacid.netmusic.client.init;

import com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer;
import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.client.api.AudioStreamHandlerManager;
import com.github.tartaricacid.netmusic.client.event.BigMegaphoneClientEvent;
import com.github.tartaricacid.netmusic.client.event.ConfigEvent;
import com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics;
import com.github.tartaricacid.netmusic.client.lyric.SideLyrics;
import com.github.tartaricacid.netmusic.client.lyric.SongCard;
import com.github.tartaricacid.netmusic.port.AllModLoadedEvent;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

public class InitEvents {
    public static void init() {
        ConfigEvent.reloadColors();

        SyncedMusicPlayer.init();
        FloatingLyrics.init();
        SideLyrics.init();
        SongCard.init();
        ClientTickEvents.END_CLIENT_TICK.register(BigMegaphoneClientEvent::onClientTick);

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> AllModLoadedEvent.invoke());
        AllModLoadedEvent.register(event -> AudioStreamHandlerManager.init());
    }
}
