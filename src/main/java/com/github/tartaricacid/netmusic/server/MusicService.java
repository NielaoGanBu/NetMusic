package com.github.tartaricacid.netmusic.server;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.network.message.MusicStartMessage;
import com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 搜索、查歌、换播放地址。全在后台线程，不占服务器主线程。
 */
public final class MusicService {
    public static final int SEARCH_LIMIT = 21;
    private static final int MAX_LYRIC = 30000;
    private static final Pattern SHORT_LINK = Pattern.compile("https?://(?:163cn\\.(?:tv|link)|c\\d*\\.y\\.qq\\.com|url\\.cn)/[\\w./?=&%-]+");
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), Thread.ofPlatform().daemon().name("NetMusic-Server-", 0).factory());
    static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("NetMusic-Timer").factory());

    static {
        POOL.allowCoreThreadTimeOut(true);
    }

    /**
     * @param url   临时播放地址，不含账号信息
     * @param cover       专辑封面的地址，没有则为空
     * @param lyric       网易云格式的歌词 JSON，有逐字时间就带上，没有歌词则为空
     * @param simpleLyric 只有整行时间的，给旧版客户端
     */
    public record Playable(String url, String lyric, String simpleLyric, String cover) {
    }

    private interface Task<T> {
        T run() throws IOException, MusicException;
    }

    private MusicService() {
    }

    public static void start() {
        AccountStore.load();
        TIMER.scheduleWithFixedDelay(QqApi::refreshIfNeeded, 1, 30, TimeUnit.MINUTES);
    }

    private static <T> CompletableFuture<T> async(Task<T> task) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return task.run();
                } catch (MusicException e) {
                    throw new CompletionException(e);
                } catch (IOException | RuntimeException e) {
                    NetMusic.LOGGER.warn("Music request failed: {}: {}", e.getClass().getSimpleName(),
                            e instanceof IOException ? e.getMessage() : "unexpected data");
                    throw new CompletionException(new MusicException("message.netmusic.server.network"));
                }
            }, POOL);
        } catch (RejectedExecutionException e) {
            return CompletableFuture.failedFuture(new MusicException("message.netmusic.server.busy"));
        }
    }

    /**
     * 失败原因对应的语言键
     */
    public static String reason(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause instanceof MusicException e ? e.langKey : "message.netmusic.server.network";
    }

    /**
     * 找歌的结果
     *
     * @param playlist 整张歌单，不是搜索结果
     * @param skipped  歌单里已经加过的或者下架了的
     * @param left     因为放不下而没拿的
     */
    public record Found(List<SongInfo> songs, boolean playlist, int skipped, int left) {
    }

    /**
     * 除了歌名和歌曲链接，还认歌单链接
     *
     * @param have 唱片机里已有的歌的地址
     * @param room 还放得下几首
     */
    public static CompletableFuture<Found> findOrImport(Provider provider, String text, Set<String> have, int room) {
        return async(() -> {
            String input = expandShortLink(text);
            PlaylistRef ref = PlaylistRef.fromUrl(input);
            if (ref == null) {
                return new Found(findNow(provider, input), false, 0, 0);
            }
            if (room <= 0) {
                throw new MusicException("gui.netmusic.player.full");
            }
            return ref.provider() == Provider.QQ ? QqApi.playlist(ref.id(), have, room) : NetEaseApi.playlist(ref.id(), have, room);
        });
    }

    /**
     * 是歌曲链接或编号就返回这一首，否则按歌名搜索
     */
    public static CompletableFuture<List<SongInfo>> find(Provider provider, String text) {
        return async(() -> findNow(provider, expandShortLink(text)));
    }

    private static List<SongInfo> findNow(Provider provider, String input) throws IOException, MusicException {
        SongRef ref = SongRef.parse(provider, input);
        if (ref != null) {
            return List.of(lookup(ref));
        }
        if (input.contains("://")) {
            throw new MusicException("message.netmusic.server.bad_link");
        }
        List<SongInfo> songs = provider == Provider.QQ ? QqApi.search(input, SEARCH_LIMIT) : NetEaseApi.search(input, SEARCH_LIMIT);
        if (songs.isEmpty()) {
            throw new MusicException("message.netmusic.server.not_found");
        }
        return songs;
    }

    public static CompletableFuture<SongInfo> lookupAsync(SongRef ref) {
        return async(() -> lookup(ref));
    }

    private static SongInfo lookup(SongRef ref) throws IOException, MusicException {
        SongInfo song;
        if (ref.provider() == Provider.QQ) {
            song = QqApi.detail(ref.id());
        } else {
            song = ref.kind() == SongRef.Kind.DJ ? NetEaseApi.dj(ref.id()) : NetEaseApi.detail(ref.id());
        }
        if (song.songName.isEmpty() || song.songTime <= 0) {
            throw new MusicException("message.netmusic.server.not_found");
        }
        return song;
    }

    private static String expandShortLink(String text) throws IOException {
        Matcher matcher = SHORT_LINK.matcher(text);
        if (!matcher.find()) {
            return text;
        }
        // 只看它跳去哪，不去访问跳转后的地址，也不带账号
        String url = matcher.group();
        for (int i = 0; i < 3; i++) {
            HttpResponse<byte[]> response = Http.send(Http.get(url, "https://y.qq.com/", ""));
            String next = response.headers().firstValue("location").orElse(null);
            if (next == null) {
                break;
            }
            next = URI.create(url).resolve(next).toString();
            if (SongRef.fromUrl(next) != null || PlaylistRef.fromUrl(next) != null || !SHORT_LINK.matcher(next).lookingAt()) {
                return next;
            }
            url = next;
        }
        return url;
    }

    /**
     * 把唱片里的地址换成能播放的地址。不是这两个平台的歌（电脑刻的直链）原样返回。
     */
    public static CompletableFuture<Playable> resolve(String songUrl) {
        SongRef ref = SongRef.fromUrl(songUrl);
        if (ref == null) {
            return CompletableFuture.completedFuture(new Playable(songUrl, "", "", ""));
        }
        return async(() -> {
            boolean qq = ref.provider() == Provider.QQ;
            String url = qq ? QqApi.playUrl(ref.id()) : NetEaseApi.playUrl(ref.id());
            String lyric = "";
            String simple = "";
            String cover = "";
            try {
                cover = qq ? QqApi.cover(ref.id()) : NetEaseApi.cover(ref);
            } catch (IOException | MusicException | RuntimeException e) {
                NetMusic.LOGGER.debug("No cover: {}", e.getClass().getSimpleName());
            }
            try {
                JsonObject json = qq ? QqApi.lyric(ref.id()) : NetEaseApi.lyric(ref.id());
                JsonObject slim = new JsonObject();
                slim.addProperty("code", 200);
                slim.add("lrc", json.get("lrc"));
                slim.add("tlyric", json.get("tlyric"));
                simple = slim.toString();
                slim.add("yrc", json.get("yrc"));
                lyric = slim.toString();
            } catch (IOException | RuntimeException e) {
                // 没歌词不影响放歌
                NetMusic.LOGGER.debug("No lyric: {}", e.getClass().getSimpleName());
            }
            simple = simple.length() > MAX_LYRIC ? "" : simple;
            return new Playable(url, lyric.length() > MusicStartMessage.MAX_LYRIC ? simple : lyric, simple, cover);
        });
    }

    /**
     * 马上续一次 QQ 音乐的登录
     */
    public static CompletableFuture<Boolean> renewQq() {
        return async(QqApi::renewNow);
    }

    /**
     * 账号状态，只有昵称和是否有效
     */
    public static CompletableFuture<String[]> status(Provider provider) {
        return async(() -> {
            JsonObject account = AccountStore.get(provider);
            if (account == null) {
                return new String[]{"command.netmusic.account.none", ""};
            }
            if (provider == Provider.NETEASE) {
                String name = NetEaseApi.nickname();
                return new String[]{name.isEmpty() ? "command.netmusic.account.expired" : "command.netmusic.account.ok", name};
            }
            boolean dated = QqApi.expiresAt(account) != 0;
            long hours = Math.max(0, QqApi.secondsLeft(account) / 3600);
            boolean expired = dated && QqApi.secondsLeft(account) < 0;
            return new String[]{expired ? "command.netmusic.account.expired" : dated ? "command.netmusic.account.qq_ok" : "command.netmusic.account.ok",
                    dated ? String.valueOf(hours) : AccountStore.string(account, "nick")};
        });
    }
}
