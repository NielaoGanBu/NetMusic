package com.github.tartaricacid.netmusic.server;

import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一首歌在平台上的编号。唱片里只存固定的歌曲页地址，播放时才由服务器换成临时播放地址。
 */
public record SongRef(Provider provider, Kind kind, String id) {
    public enum Kind {SONG, DJ}

    private static final Pattern NETEASE_OUTER = Pattern.compile("music\\.163\\.com/song/media/outer/url\\?id=(\\d{1,19})");
    private static final Pattern NETEASE_SONG = Pattern.compile("music\\.163\\.com/(?:#/)?(?:m/)?song(?:\\?(?:[^\\s#]*&)?id=|/)(\\d{1,19})");
    private static final Pattern NETEASE_DJ = Pattern.compile("(?:music\\.163\\.com/(?:#/)?(?:m/)?(?:dj|program)\\?(?:[^\\s#]*&)?id=|^dj/)(\\d{1,19})");
    private static final Pattern QQ_DETAIL = Pattern.compile("y\\.qq\\.com/\\S*?(?:songDetail|song)/([0-9A-Za-z]{14})(?![0-9A-Za-z])");
    private static final Pattern QQ_QUERY = Pattern.compile("y\\.qq\\.com/\\S*?[?&]songmid=([0-9A-Za-z]{14})(?![0-9A-Za-z])");
    private static final Pattern QQ_NUMBER = Pattern.compile("y\\.qq\\.com/\\S*?(?:[?&]songid=|songDetail/)(\\d{1,12})(?![0-9A-Za-z])");
    private static final Pattern QQ_MID = Pattern.compile("^00[0-9A-Za-z]{12}$");
    private static final Pattern NUMBER = Pattern.compile("^\\d{4,19}$");

    public String url() {
        return provider == Provider.QQ
                ? "https://y.qq.com/n/ryqq/songDetail/" + id
                : "https://music.163.com/song/media/outer/url?id=" + id + ".mp3";
    }

    /**
     * 从链接（或带链接的分享文字）里找歌曲
     */
    @Nullable
    public static SongRef fromUrl(@Nullable String text) {
        if (StringUtils.isBlank(text)) {
            return null;
        }
        Matcher m;
        if ((m = NETEASE_OUTER.matcher(text)).find() || (m = NETEASE_SONG.matcher(text)).find()) {
            return new SongRef(Provider.NETEASE, Kind.SONG, m.group(1));
        }
        if ((m = NETEASE_DJ.matcher(text.trim())).find()) {
            return new SongRef(Provider.NETEASE, Kind.DJ, m.group(1));
        }
        if ((m = QQ_DETAIL.matcher(text)).find() || (m = QQ_QUERY.matcher(text)).find() || (m = QQ_NUMBER.matcher(text)).find()) {
            return new SongRef(Provider.QQ, Kind.SONG, m.group(1));
        }
        return null;
    }

    /**
     * 链接之外还认单独的编号，编号按当前选中的平台理解
     */
    @Nullable
    public static SongRef parse(Provider selected, String text) {
        SongRef ref = fromUrl(text);
        if (ref != null) {
            return ref;
        }
        String trimmed = text.trim();
        if (selected == Provider.NETEASE && NUMBER.matcher(trimmed).matches()) {
            return new SongRef(Provider.NETEASE, Kind.SONG, trimmed);
        }
        if (selected == Provider.QQ && QQ_MID.matcher(trimmed).matches()) {
            return new SongRef(Provider.QQ, Kind.SONG, trimmed);
        }
        return null;
    }
}
