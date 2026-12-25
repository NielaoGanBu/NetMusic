package nmtest;

import com.github.tartaricacid.netmusic.server.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import org.slf4j.LoggerFactory;

public class ApiCheck implements ModInitializer {
    static void log(String s) { LoggerFactory.getLogger("nmtest").info("CHECK {}", s); }

    static void find(Provider p, String text) {
        try {
            var songs = MusicService.find(p, text).join();
            var s = songs.getFirst();
            log(p + " [" + text + "] -> " + songs.size() + " | " + s.songName + " " + s.artists + " " + s.songTime + "s vip=" + s.vip + " " + s.songUrl);
        } catch (Exception e) { log(p + " [" + text + "] -> " + MusicService.reason(e)); }
    }

    static void play(String url) {
        try {
            var r = MusicService.resolve(url).join();
            log("play " + url + " -> " + java.net.URI.create(r.url()).getHost() + " lyric=" + r.lyric().length());
        } catch (Exception e) { log("play " + url + " -> " + MusicService.reason(e)); }
    }

    @Override
    public void onInitialize() {
        if (System.getProperty("nmtest.api") == null) return;
        ServerLifecycleEvents.SERVER_STARTED.register(server -> Thread.ofPlatform().daemon().start(() -> {
            find(Provider.NETEASE, "周杰伦 晴天");
            find(Provider.QQ, "周杰伦 晴天");
            find(Provider.NETEASE, "430297457");
            find(Provider.NETEASE, "分享C418的单曲《Sweden》: https://music.163.com/song?id=4010229&userid=1 (来自@网易云音乐)");
            find(Provider.QQ, "https://music.163.com/#/song?id=430297457");
            find(Provider.NETEASE, "https://y.music.163.com/m/song?id=430297457&uct2=x");
            find(Provider.NETEASE, "https://y.qq.com/n/ryqq/songDetail/0039MnYb0qxYhV");
            find(Provider.QQ, "0039MnYb0qxYhV");
            find(Provider.QQ, "https://i.y.qq.com/v8/playsong.html?songid=97773&songtype=0");
            find(Provider.QQ, "https://i.y.qq.com/v8/playsong.html?ADTAG=x&songmid=0039MnYb0qxYhV#w");
            find(Provider.NETEASE, "https://example.com/a.mp3");
            find(Provider.NETEASE, "99999999999999");
            find(Provider.QQ, "zzqqxx\"}],\"x\":1");
            play("https://music.163.com/song/media/outer/url?id=430297457.mp3");
            play("https://music.163.com/song/media/outer/url?id=4010229.mp3");
            play("https://y.qq.com/n/ryqq/songDetail/0039MnYb0qxYhV");
            play("https://example.com/direct.mp3");
            for (QrLogin.Method p : QrLogin.Method.values()) {
                try {
                    var code = QrLogin.start(p, st -> log(p + " login state " + st));
                    log(p + " QR size " + code.size());
                    java.nio.file.Files.writeString(java.nio.file.Path.of("qr-" + p.id + ".txt"), code.toText());
                } catch (Exception e) { log(p + " QR " + e); }
            }
            try { WxCheck.run(ApiCheck::log); } catch (Throwable e) { log("WX " + e + " " + e.getCause()); }
            log("done");
        }));
    }
}
