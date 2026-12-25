package com.github.tartaricacid.netmusic.server;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;

import static com.github.tartaricacid.netmusic.server.AccountStore.number;
import static com.github.tartaricacid.netmusic.server.AccountStore.string;

public final class QqApi {
    private static final String API = "https://u.y.qq.com/cgi-bin/musicu.fcg";
    private static final String REFERER = "https://y.qq.com/";
    private static final String GUID = "10000";
    private static final String DEFAULT_CDN = "https://isure.stream.qqmusic.qq.com/";

    private QqApi() {
    }

    /**
     * 请求太多，平台暂时不理
     */
    private static final long CODE_TOO_MANY = 2001;
    private static final int PLAYLIST_PAGE = 200;
    private static final long CODE_LOGIN_INVALID = 1000;
    private static final long CODE_LOGIN_EXPIRED = 104401;
    private static final long RENEW_INTERVAL_NANOS = 20 * 60_000_000_000L;
    private static final long SEARCH_PAUSE_NANOS = 60_000_000_000L;
    private static final Recent<List<SongInfo>> SEARCHES = new Recent<>(200, 10);
    private static final Recent<JsonObject> TRACKS = new Recent<>(500, 24 * 60);
    private static volatile long searchResumeNanos = System.nanoTime();
    private static long lastRenewNanos = System.nanoTime() - RENEW_INTERVAL_NANOS;

    static JsonObject call(JsonObject comm, String module, String method, JsonObject param, String cookie) throws IOException {
        JsonObject request = new JsonObject();
        request.addProperty("module", module);
        request.addProperty("method", method);
        request.add("param", param);
        JsonObject body = new JsonObject();
        body.add("comm", comm);
        body.add("req_1", request);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(API))
                .header("Content-Type", "application/json").header("Referer", REFERER)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        if (!cookie.isEmpty()) {
            builder.header("Cookie", cookie);
        }
        JsonObject response = Http.json(builder).getAsJsonObject("req_1");
        if (response == null) {
            throw new IOException("empty response");
        }
        return response;
    }

    private static JsonObject data(JsonObject response) throws IOException {
        if (number(response, "code") != 0 || !response.has("data") || !response.get("data").isJsonObject()) {
            throw new RefusedException(number(response, "code"));
        }
        return response.getAsJsonObject("data");
    }

    private static final class RefusedException extends IOException {
        final long code;

        RefusedException(long code) {
            super("QQ Music returned code " + code);
            this.code = code;
        }
    }

    private interface Request {
        JsonObject send(@Nullable JsonObject account) throws IOException;
    }

    /**
     * 带着登录状态去问，不登录的请求很快就会被平台拦下。平台说登录失效时，先续一次再问
     */
    private static JsonObject signedIn(Request request) throws IOException {
        JsonObject account = AccountStore.get(Provider.QQ);
        try {
            return request.send(account);
        } catch (RefusedException e) {
            if (account == null || e.code != CODE_LOGIN_INVALID && e.code != CODE_LOGIN_EXPIRED || !renew()) {
                throw e;
            }
            return request.send(AccountStore.get(Provider.QQ));
        }
    }

    private static JsonObject comm(int ct, int cv, @Nullable JsonObject account) {
        JsonObject comm = new JsonObject();
        comm.addProperty("ct", ct);
        comm.addProperty("cv", cv);
        comm.addProperty("format", "json");
        comm.addProperty("uin", account == null ? "0" : string(account, "musicid"));
        if (account != null) {
            comm.addProperty("tmeAppID", "qqmusic");
            comm.addProperty("tmeLoginType", loginType(account));
            comm.addProperty("authst", string(account, "musickey"));
        }
        return comm;
    }

    /**
     * 1 是微信，2 是 QQ。以前存的账号没有这一项，都是 QQ
     */
    private static int loginType(JsonObject account) {
        return number(account, "loginType") == QrLogin.WECHAT_TYPE ? QrLogin.WECHAT_TYPE : QrLogin.QQ_TYPE;
    }

    private static String cookie(@Nullable JsonObject account) {
        if (account == null) {
            return "";
        }
        String id = string(account, "musicid");
        String key = string(account, "musickey");
        return "uin=" + id + "; qqmusic_key=" + key + "; qm_keyst=" + key + "; tmeLoginType=" + loginType(account);
    }

    /**
     * 搜过的词 10 分钟内不再问平台。被拒之后先停一会儿，接着问只会被拦得更久
     */
    static List<SongInfo> search(String text, int limit) throws IOException, MusicException {
        List<SongInfo> known = SEARCHES.get(text);
        if (known != null) {
            // 刻录机会改拿到的歌曲信息，给一份副本
            return known.stream().map(SongInfo::clone).toList();
        }
        if (System.nanoTime() - searchResumeNanos < 0) {
            throw new MusicException("message.netmusic.server.qq_busy");
        }
        try {
            List<SongInfo> songs = searchOnce(text, limit);
            // 这个接口偶尔返回空列表，隔一会儿再问就有了
            if (songs.isEmpty()) {
                LockSupport.parkNanos(800_000_000L);
                songs = searchOnce(text, limit);
            }
            if (!songs.isEmpty()) {
                SEARCHES.put(text, songs.stream().map(SongInfo::clone).toList());
            }
            return songs;
        } catch (RefusedException e) {
            if (e.code != CODE_TOO_MANY) {
                throw e;
            }
            searchResumeNanos = System.nanoTime() + SEARCH_PAUSE_NANOS;
            NetMusic.LOGGER.warn("QQ Music refused a search (2001, signed in: {}), pausing searches for a minute", AccountStore.get(Provider.QQ) != null);
            throw new MusicException("message.netmusic.server.qq_busy");
        }
    }

    private static List<SongInfo> searchOnce(String text, int limit) throws IOException {
        JsonObject param = new JsonObject();
        param.addProperty("query", text);
        param.addProperty("search_type", 0);
        param.addProperty("num_per_page", limit);
        param.addProperty("page_num", 1);
        JsonObject body = signedIn(account -> data(call(comm(19, 1859, account), "music.search.SearchCgiService", "DoSearchForQQMusicDesktop", param, cookie(account)))).getAsJsonObject("body");
        List<SongInfo> songs = new ArrayList<>();
        JsonElement list = null;
        if (body != null && body.has("song") && body.get("song").isJsonObject()) {
            list = body.getAsJsonObject("song").get("list");
        }
        if (list != null && list.isJsonArray()) {
            for (JsonElement element : list.getAsJsonArray()) {
                songs.add(toSong(element.getAsJsonObject()));
            }
        }
        return songs;
    }

    static MusicService.Found playlist(String id, Set<String> have, int room) throws IOException, MusicException {
        Set<String> seen = new HashSet<>(have);
        List<SongInfo> songs = new ArrayList<>();
        int skipped = 0;
        int read = 0;
        long total = 0;
        // 一页最多给这么多，前面的都加过时才需要往后翻
        for (int page = 0; page < 5 && songs.size() < room; page++) {
            JsonObject param = new JsonObject();
            param.addProperty("disstid", Long.parseLong(id));
            param.addProperty("enc_host_uin", "");
            param.addProperty("tag", 1);
            param.addProperty("userinfo", 1);
            param.addProperty("song_begin", read);
            param.addProperty("song_num", PLAYLIST_PAGE);
            JsonObject data;
            try {
                data = signedIn(account -> data(call(comm(24, 0, account), "music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo", param, cookie(account))));
            } catch (RefusedException e) {
                if (e.code == CODE_TOO_MANY) {
                    throw new MusicException("message.netmusic.server.qq_busy");
                }
                throw new MusicException("message.netmusic.server.playlist_missing");
            }
            total = number(data, "total_song_num");
            JsonElement list = data.get("songlist");
            if (list == null || !list.isJsonArray() || list.getAsJsonArray().isEmpty()) {
                break;
            }
            for (JsonElement element : list.getAsJsonArray()) {
                if (songs.size() >= room) {
                    break;
                }
                read++;
                SongInfo song = toSong(element.getAsJsonObject());
                // 本地上传的歌没有编号，放不了
                if (string(element.getAsJsonObject(), "mid").isEmpty() || song.songName.isEmpty() || song.songTime <= 0 || !seen.add(song.songUrl)) {
                    skipped++;
                } else {
                    songs.add(song);
                }
            }
            if (read >= total) {
                break;
            }
        }
        if (read == 0) {
            throw new MusicException("message.netmusic.server.playlist_empty");
        }
        return new MusicService.Found(songs, true, skipped, (int) Math.max(0, total - read));
    }

    /**
     * @param id 14 位的 songmid，或者分享链接里的数字编号
     */
    private static JsonObject track(String id) throws IOException, MusicException {
        JsonObject known = TRACKS.get(id);
        if (known != null) {
            return known;
        }
        JsonObject param = new JsonObject();
        if (id.length() < 14) {
            param.addProperty("song_id", Long.parseLong(id));
        } else {
            param.addProperty("song_mid", id);
        }
        param.addProperty("song_type", 0);
        JsonObject response = call(comm(24, 0, null), "music.pf_song_detail_svr", "get_song_detail_yqq", param, "");
        JsonObject data = response.has("data") && response.get("data").isJsonObject() ? response.getAsJsonObject("data") : new JsonObject();
        if (!data.has("track_info") || string(data.getAsJsonObject("track_info"), "mid").isEmpty()) {
            throw new MusicException("message.netmusic.server.not_found");
        }
        TRACKS.put(id, data.getAsJsonObject("track_info"));
        return data.getAsJsonObject("track_info");
    }

    static SongInfo detail(String id) throws IOException, MusicException {
        return toSong(track(id));
    }

    static String cover(String id) throws IOException, MusicException {
        JsonObject track = track(id);
        String album = track.has("album") && track.get("album").isJsonObject() ? string(track.getAsJsonObject("album"), "mid") : "";
        return album.isEmpty() ? "" : "https://y.gtimg.cn/music/photo_new/T002R150x150M000" + album + ".jpg";
    }

    private static SongInfo toSong(JsonObject song) {
        SongInfo info = new SongInfo();
        info.songUrl = new SongRef(Provider.QQ, SongRef.Kind.SONG, string(song, "mid")).url();
        info.songName = string(song, "name");
        info.songTime = (int) number(song, "interval");
        info.vip = song.has("pay") && song.get("pay").isJsonObject() && number(song.getAsJsonObject("pay"), "pay_play") == 1;
        info.artists = new ArrayList<>();
        if (song.has("singer") && song.get("singer").isJsonArray()) {
            for (JsonElement singer : song.getAsJsonArray("singer")) {
                String name = string(singer.getAsJsonObject(), "name");
                if (!name.isEmpty()) {
                    info.artists.add(name);
                }
            }
        }
        return info;
    }

    static String playUrl(String id) throws IOException, MusicException {
        JsonObject track = track(id);
        String mid = string(track, "mid");
        String media = track.has("file") && track.get("file").isJsonObject() ? string(track.getAsJsonObject("file"), "media_mid") : "";
        if (media.isEmpty()) {
            media = mid;
        }
        JsonObject account = AccountStore.get(Provider.QQ);
        // 登录过期时平台不报错，只是不给地址，所以先看时间
        if (account != null && expiresAt(account) != 0 && secondsLeft(account) < 600 && renew()) {
            account = AccountStore.get(Provider.QQ);
        }
        // 320k 要会员，拿不到就用 128k
        String[] files = {"M800" + media + ".mp3", "M500" + media + ".mp3"};
        String url = "";
        try {
            url = vkey("music.vkey.GetVkey", "UrlGetVkey", mid, files, account);
        } catch (IOException e) {
            NetMusic.LOGGER.warn("QQ Music play address: first endpoint failed ({})", e.getMessage());
        }
        if (url.isEmpty()) {
            url = vkey("vkey.GetVkeyServer", "CgiGetVkey", mid, files, account);
        }
        if (url.isEmpty()) {
            throw new MusicException(account == null || expiresAt(account) != 0 && secondsLeft(account) < 0
                    ? "message.netmusic.server.need_login_qq" : "message.netmusic.server.no_right_qq");
        }
        return url;
    }

    private static String vkey(String module, String method, String mid, String[] files, @Nullable JsonObject account) throws IOException {
        JsonObject param = new JsonObject();
        JsonArray names = new JsonArray();
        JsonArray mids = new JsonArray();
        JsonArray types = new JsonArray();
        for (String file : files) {
            names.add(file);
            mids.add(mid);
            types.add(0);
        }
        param.add("filename", names);
        param.add("songmid", mids);
        param.add("songtype", types);
        param.addProperty("guid", GUID);
        param.addProperty("uin", account == null ? "0" : string(account, "musicid"));
        param.addProperty("loginflag", 1);
        param.addProperty("platform", "20");
        JsonObject data = data(call(comm(24, 0, account), module, method, param, cookie(account)));
        String cdn = DEFAULT_CDN;
        if (data.has("sip") && data.get("sip").isJsonArray() && !data.getAsJsonArray("sip").isEmpty()) {
            cdn = data.getAsJsonArray("sip").get(0).getAsString();
        }
        if (data.has("midurlinfo") && data.get("midurlinfo").isJsonArray()) {
            for (JsonElement element : data.getAsJsonArray("midurlinfo")) {
                String path = string(element.getAsJsonObject(), "purl");
                if (!path.isEmpty()) {
                    return cdn + path;
                }
            }
        }
        return "";
    }

    /**
     * 转成网易云歌词的格式，客户端只认这一种
     */
    static JsonObject lyric(String id) throws IOException, MusicException {
        String mid = id.length() < 14 ? string(track(id), "mid") : id;
        JsonObject response = Http.json(Http.get(
                "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?format=json&nobase64=1&songmid=" + mid, REFERER, ""));
        JsonObject result = new JsonObject();
        result.addProperty("code", 200);
        result.add("lrc", lyricPart(string(response, "lyric")));
        result.add("tlyric", lyricPart(string(response, "trans")));
        try {
            result.add("yrc", lyricPart(wordLyric(mid)));
        } catch (IOException | RuntimeException e) {
            // 没有逐字的就用整行的
            NetMusic.LOGGER.debug("No word lyric: {}", e.toString());
        }
        return result;
    }

    private static String wordLyric(String mid) throws IOException {
        JsonObject param = new JsonObject();
        param.addProperty("songMid", mid);
        param.addProperty("type", 1);
        param.addProperty("crypt", 1);
        param.addProperty("qrc", 1);
        String lyric = string(data(call(comm(24, 0, null), "music.musichallSong.PlayLyricInfo", "GetPlayLyricInfo", param, "")), "lyric");
        return lyric.isEmpty() ? "" : QrcDecoder.toYrc(QrcDecoder.decrypt(lyric));
    }

    private static JsonObject lyricPart(String text) {
        JsonObject part = new JsonObject();
        part.addProperty("lyric", unescape(text));
        return part;
    }

    static String unescape(String text) {
        return text.replace("&#10;", "\n").replace("&#13;", "").replace("&#32;", " ")
                .replace("&#40;", "(").replace("&#41;", ")").replace("&#45;", "-").replace("&#46;", ".")
                .replace("&#58;", ":").replace("&#39;", "'").replace("&apos;", "'").replace("&quot;", "\"").replace("&amp;", "&");
    }

    static long expiresAt(JsonObject account) {
        long created = number(account, "musickeyCreateTime");
        long lifetime = number(account, "keyExpiresIn");
        return created == 0 || lifetime == 0 ? 0 : created + lifetime;
    }

    static long secondsLeft(JsonObject account) {
        return expiresAt(account) - System.currentTimeMillis() / 1000;
    }

    /**
     * 自动续了好几次都没成，剩下不到 12 小时了
     */
    public static boolean needsAttention() {
        JsonObject account = AccountStore.get(Provider.QQ);
        return account != null && expiresAt(account) != 0 && secondsLeft(account) < 12 * 3600;
    }

    /**
     * 登录状态大约 3 天。用掉一半就开始续，续不上每半小时再试，离到期还有一天多，足够等网络恢复。
     */
    static void refreshIfNeeded() {
        JsonObject account = AccountStore.get(Provider.QQ);
        if (account == null) {
            return;
        }
        long expiresAt = expiresAt(account);
        if (expiresAt != 0 && secondsLeft(account) < number(account, "keyExpiresIn") / 2) {
            renew();
        }
    }

    /**
     * @return 续上了；连着调用时，20 分钟内只真的去续一次
     */
    static synchronized boolean renew() {
        return System.nanoTime() - lastRenewNanos >= RENEW_INTERVAL_NANOS && renewNow();
    }

    static synchronized boolean renewNow() {
        JsonObject account = AccountStore.get(Provider.QQ);
        if (account == null) {
            return false;
        }
        lastRenewNanos = System.nanoTime();
        try {
            JsonObject param = new JsonObject();
            for (String key : new String[]{"openid", "access_token", "refresh_token", "refresh_key", "musickey", "unionid"}) {
                param.addProperty(key, string(account, key));
            }
            param.addProperty("musicid", number(account, "musicid"));
            param.addProperty("expired_in", number(account, "expired_at"));
            param.addProperty("loginMode", 2);
            JsonObject fresh = data(call(comm(11, 14090508, account), "music.login.LoginServer", "Login", param, cookie(account)));
            // 等待期间服主可能重新扫码或退出了，别把旧账号写回去
            JsonObject now = AccountStore.get(Provider.QQ);
            if (now == null || !string(now, "musickey").equals(string(account, "musickey"))) {
                return now != null;
            }
            saveLogin(fresh, account, loginType(account));
            NetMusic.LOGGER.info("QQ Music login renewed");
            return true;
        } catch (IOException | RuntimeException e) {
            NetMusic.LOGGER.warn("Could not renew the QQ Music login, will try again ({})",
                    e instanceof RefusedException ? e.getMessage() : e.getClass().getSimpleName());
            return false;
        }
    }

    static void saveLogin(JsonObject fresh, @Nullable JsonObject old, int loginType) throws IOException {
        if (string(fresh, "musickey").isEmpty()) {
            throw new IOException("no login in response");
        }
        JsonObject account = old == null ? new JsonObject() : old;
        for (String key : new String[]{"musicid", "musickey", "keyExpiresIn", "musickeyCreateTime", "refresh_key",
                "refresh_token", "openid", "access_token", "unionid", "expired_at", "nick"}) {
            String value = string(fresh, key);
            if (!value.isEmpty()) {
                account.addProperty(key, value);
            }
        }
        if (string(fresh, "musickeyCreateTime").isEmpty()) {
            account.addProperty("musickeyCreateTime", System.currentTimeMillis() / 1000);
        }
        account.addProperty("loginType", loginType);
        AccountStore.put(Provider.QQ, account);
    }
}
