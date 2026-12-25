package com.github.tartaricacid.netmusic.client.audio;

import com.github.tartaricacid.netmusic.api.NetEaseMusic;
import com.github.tartaricacid.netmusic.api.NetWorker;
import com.github.tartaricacid.netmusic.client.api.AudioStreamHandlerManager;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/**
 * 中途加入时直接从歌曲中间下载，不用把前面几分钟全下一遍。
 * 只处理固定码率的 mp3（两个平台给的都是），其他情况从头下载再快进。
 */
final class Mp3Seek {
    private static final int HEAD = 64 * 1024;
    private static final int[] BITRATES = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0};
    private static final int[] SAMPLE_RATES = {44100, 48000, 32000, 0};

    /**
     * @param startMs 这个流的第一个采样在歌曲里的位置
     */
    record Opened(AudioInputStream stream, long startMs) {
    }

    private Mp3Seek() {
    }

    static Opened open(URL url, long targetMs) throws UnsupportedAudioFileException, IOException {
        if (targetMs > 15_000 && url.getProtocol().startsWith("http")) {
            Opened opened = trySeek(url, targetMs - 1500);
            if (opened != null) {
                return opened;
            }
        }
        return new Opened(AudioStreamHandlerManager.handle(url), 0);
    }

    private static Opened trySeek(URL url, long targetMs) {
        try {
            HttpResponse<InputStream> response = NetWorker.send(request(url, "bytes=0-" + (HEAD - 1)), HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 206) {
                response.body().close();
                return null;
            }
            byte[] head;
            try (InputStream body = response.body()) {
                head = body.readNBytes(HEAD);
            }
            int offset = audioStart(head);
            int bitrate = offset < 0 ? 0 : cbrBitrate(head, offset);
            if (bitrate == 0) {
                return null;
            }
            long start = offset + targetMs * bitrate / 8;
            Function<Long, HttpRequest> request = from -> request(url, "bytes=" + (start + from) + "-");
            AudioInputStream stream = AudioSystem.getAudioInputStream(new MusicBufferedInputStream(new ChunkedAudioStream(request)));
            return new Opened(stream, targetMs);
        } catch (IOException | UnsupportedAudioFileException | RuntimeException e) {
            // 快进只是省流量，不成就从头下载
            return null;
        }
    }

    private static HttpRequest request(URL url, String range) {
        return HttpRequest.newBuilder(URI.create(url.toString()))
                .header("User-Agent", NetEaseMusic.getUserAgent()).header("Range", range).GET().build();
    }

    private static int audioStart(byte[] head) {
        int offset = 0;
        if (head.length > 10 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
            offset = 10 + ((head[6] & 127) << 21 | (head[7] & 127) << 14 | (head[8] & 127) << 7 | head[9] & 127);
        }
        for (int i = offset; i >= 0 && i < head.length - 4; i++) {
            int length = frameLength(head, i);
            // 连续两帧都对得上才算找到
            if (length > 0 && i + length < head.length - 4 && frameLength(head, i + length) > 0) {
                return i;
            }
        }
        return -1;
    }

    private static int frameLength(byte[] b, int i) {
        // MPEG-1 Layer III
        if ((b[i] & 255) != 255 || (b[i + 1] & 0xFE) != 0xFA) {
            return 0;
        }
        int bitrate = BITRATES[(b[i + 2] & 255) >> 4];
        int rate = SAMPLE_RATES[(b[i + 2] >> 2) & 3];
        return bitrate == 0 || rate == 0 ? 0 : 144_000 * bitrate / rate + ((b[i + 2] >> 1) & 1);
    }

    /**
     * @return 每秒千比特数；可变码率返回 0
     */
    private static int cbrBitrate(byte[] head, int offset) {
        int first = frameLength(head, offset);
        String tag = new String(head, offset, Math.min(first, head.length - offset), StandardCharsets.ISO_8859_1);
        if (tag.contains("Xing") || tag.contains("VBRI")) {
            return 0;
        }
        int i = offset + first;
        int bitrate = BITRATES[(head[i + 2] & 255) >> 4];
        while (i < head.length - 4) {
            int length = frameLength(head, i);
            if (length == 0 || BITRATES[(head[i + 2] & 255) >> 4] != bitrate) {
                return 0;
            }
            i += length;
        }
        return bitrate;
    }
}
