package com.github.tartaricacid.netmusic.init;

import com.github.tartaricacid.netmusic.NetMusic;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.TicketType;

public class InitTickets {
    /**
     * 正在放歌的唱片机，每 2 秒续一次，5 秒到期
     */
    public static final TicketType PLAYING = Registry.register(BuiltInRegistries.TICKET_TYPE,
            Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "playing"),
            new TicketType(100, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));

    public static void init() {
    }
}
