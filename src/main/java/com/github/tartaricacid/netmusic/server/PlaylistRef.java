package com.github.tartaricacid.netmusic.server;

import org.jspecify.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 平台上的一张歌单
 */
public record PlaylistRef(Provider provider, String id) {
    private static final Pattern NETEASE = Pattern.compile("music\\.163\\.com/(?:#/)?(?:m/|my/m/music/)?(?:playlist|discover/toplist)(?:/|\\?(?:[^\\s#]*&)?id=)(\\d{1,19})");
    private static final Pattern QQ_PATH = Pattern.compile("y\\.qq\\.com/\\S*?playlist/(\\d{1,19})");
    private static final Pattern QQ_QUERY = Pattern.compile("y\\.qq\\.com/\\S*?(?:taoge|playlist)(?:\\.html)?\\?(?:[^\\s#]*&)?id=(\\d{1,19})");

    @Nullable
    public static PlaylistRef fromUrl(String text) {
        Matcher m;
        if ((m = NETEASE.matcher(text)).find()) {
            return new PlaylistRef(Provider.NETEASE, m.group(1));
        }
        if ((m = QQ_PATH.matcher(text)).find() || (m = QQ_QUERY.matcher(text)).find()) {
            return new PlaylistRef(Provider.QQ, m.group(1));
        }
        return null;
    }
}
