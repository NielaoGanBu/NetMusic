package com.github.tartaricacid.netmusic.server;

import com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.apache.commons.lang3.StringUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.github.tartaricacid.netmusic.server.AccountStore.number;
import static com.github.tartaricacid.netmusic.server.AccountStore.string;

final class NetEaseApi {
    private static final String HOST = "https://music.163.com";
    private static final String REFERER = HOST + "/";

    private NetEaseApi() {
    }

    private static String cookie() {
        String cookie = string(AccountStore.get(Provider.NETEASE), "cookie");
        // 没登录时单独带 os=pc 会被当成异常客户端拦下来
        return cookie.isEmpty() ? "" : cookie + "; os=pc; appver=8.9.70";
    }

    private static JsonObject call(String path) throws IOException {
        return Http.json(Http.get(HOST + path, REFERER, cookie()));
    }

    static List<SongInfo> search(String text, int limit) throws IOException {
        JsonObject result = call("/api/cloudsearch/pc?type=1&limit=" + limit + "&s=" + Http.encode(text)).getAsJsonObject("result");
        List<SongInfo> songs = new ArrayList<>();
        if (result != null && result.has("songs")) {
            for (JsonElement element : result.getAsJsonArray("songs")) {
                songs.add(toSong(element.getAsJsonObject()));
            }
        }
        return songs;
    }

    static SongInfo detail(String id) throws IOException, MusicException {
        return toSong(song(id));
    }

    static String cover(SongRef ref) throws IOException, MusicException {
        if (ref.kind() == SongRef.Kind.DJ) {
            return "";
        }
        JsonObject song = song(ref.id());
        String url = song.has("al") && song.get("al").isJsonObject() ? string(song.getAsJsonObject("al"), "picUrl") : "";
        return url.isEmpty() ? "" : url.replaceFirst("^http:", "https:") + "?param=150y150";
    }

    private static JsonObject song(String id) throws IOException, MusicException {
        JsonArray songs = call("/api/v3/song/detail?c=" + Http.encode("[{\"id\":" + id + "}]")).getAsJsonArray("songs");
        if (songs == null || songs.isEmpty()) {
            throw new MusicException("message.netmusic.server.not_found");
        }
        return songs.get(0).getAsJsonObject();
    }

    /**
     * 歌单里先只给编号，要的那些再查一次歌名
     */
    static MusicService.Found playlist(String id, Set<String> have, int room) throws IOException, MusicException {
        JsonObject response = call("/api/v6/playlist/detail?n=0&s=0&id=" + id);
        if (!response.has("playlist") || !response.get("playlist").isJsonObject()) {
            throw new MusicException("message.netmusic.server.playlist_missing");
        }
        JsonElement all = response.getAsJsonObject("playlist").get("trackIds");
        Set<String> wanted = new LinkedHashSet<>();
        int total = 0;
        if (all != null && all.isJsonArray()) {
            for (JsonElement element : all.getAsJsonArray()) {
                String song = string(element.getAsJsonObject(), "id");
                total++;
                if (!have.contains(new SongRef(Provider.NETEASE, SongRef.Kind.SONG, song).url())) {
                    wanted.add(song);
                }
            }
        }
        if (total == 0) {
            throw new MusicException("message.netmusic.server.playlist_empty");
        }
        int skipped = total - wanted.size();
        List<String> take = wanted.stream().limit(room).toList();
        List<SongInfo> songs = new ArrayList<>();
        if (!take.isEmpty()) {
            JsonObject detail = call("/api/v3/song/detail?c=" + Http.encode(take.stream()
                    .map(song -> "{\"id\":" + song + "}").collect(Collectors.joining(",", "[", "]"))));
            Set<String> gone = new HashSet<>();
            if (detail.has("privileges") && detail.get("privileges").isJsonArray()) {
                for (JsonElement element : detail.getAsJsonArray("privileges")) {
                    // 负数是下架了的
                    if (number(element.getAsJsonObject(), "st") < 0) {
                        gone.add(string(element.getAsJsonObject(), "id"));
                    }
                }
            }
            if (!detail.has("songs") || !detail.get("songs").isJsonArray()) {
                throw new IOException("no songs in response");
            }
            for (JsonElement element : detail.getAsJsonArray("songs")) {
                SongInfo song = toSong(element.getAsJsonObject());
                if (!song.songName.isEmpty() && song.songTime > 0 && !gone.contains(string(element.getAsJsonObject(), "id"))) {
                    songs.add(song);
                }
            }
        }
        return new MusicService.Found(songs, true, skipped + take.size() - songs.size(), wanted.size() - take.size());
    }

    /**
     * 电台节目对应的歌曲编号
     */
    static SongInfo dj(String id) throws IOException, MusicException {
        JsonObject program = call("/api/dj/program/detail?id=" + id).getAsJsonObject("program");
        if (program == null || !program.has("mainSong") || !program.get("mainSong").isJsonObject()) {
            throw new MusicException("message.netmusic.server.not_found");
        }
        return toSong(program.getAsJsonObject("mainSong"));
    }

    private static SongInfo toSong(JsonObject song) {
        SongInfo info = new SongInfo();
        info.songUrl = new SongRef(Provider.NETEASE, SongRef.Kind.SONG, string(song, "id")).url();
        info.songName = string(song, "name");
        info.songTime = (int) ((song.has("dt") ? number(song, "dt") : number(song, "duration")) / 1000);
        info.vip = number(song, "fee") == 1;
        info.artists = new ArrayList<>();
        JsonElement artists = song.has("ar") ? song.get("ar") : song.get("artists");
        if (artists != null && artists.isJsonArray()) {
            for (JsonElement artist : artists.getAsJsonArray()) {
                String name = string(artist.getAsJsonObject(), "name");
                if (!name.isEmpty()) {
                    info.artists.add(name);
                }
            }
        }
        return info;
    }

    static String playUrl(String id) throws IOException, MusicException {
        JsonArray data = call("/api/song/enhance/player/url/v1?ids=%5B" + id + "%5D&level=exhigh&encodeType=mp3").getAsJsonArray("data");
        JsonObject song = data == null || data.isEmpty() ? new JsonObject() : data.get(0).getAsJsonObject();
        String url = string(song, "url");
        // 没有会员时平台只给 30 秒试听，不当成整首歌放
        boolean trial = song.has("freeTrialInfo") && song.get("freeTrialInfo").isJsonObject();
        if (StringUtils.isBlank(url) || trial) {
            throw new MusicException(AccountStore.get(Provider.NETEASE) == null
                    ? "message.netmusic.server.need_login_163" : "message.netmusic.server.no_right_163");
        }
        return url;
    }

    static JsonObject lyric(String id) throws IOException {
        return call("/api/song/lyric/v1?cp=false&lv=0&tv=0&yv=0&id=" + id);
    }

    /**
     * @return 登录的昵称；登录失效时为空
     */
    static String nickname() throws IOException {
        JsonObject response = call("/api/nuser/account/get");
        return response.has("profile") && response.get("profile").isJsonObject()
                ? string(response.getAsJsonObject("profile"), "nickname") : "";
    }
}
