package com.github.tartaricacid.netmusic.server;

import org.jspecify.annotations.Nullable;

public enum Provider {
    NETEASE("163"), QQ("qq");

    public final String id;

    Provider(String id) {
        this.id = id;
    }

    public String langKey() {
        return "netmusic.provider." + id;
    }

    @Nullable
    public static Provider byId(String id) {
        for (Provider provider : values()) {
            if (provider.id.equals(id)) {
                return provider;
            }
        }
        return null;
    }
}
