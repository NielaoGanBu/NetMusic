package com.github.tartaricacid.netmusic.client.audio;

import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 跟着时钟走的音频流：开始出声的那一刻，从“现在该放到的位置”取数据。
 * 提前就绪就先补静音；中途网络卡住也先放静音，数据到了把落下的部分跳过去，不会越放越慢。
 */
public class SyncedAudioStream implements AudioStream {
    private static final int CHUNK_MS = 200;
    /**
     * 声音引擎一开始就要走 4 秒的数据
     */
    private static final int START_BUFFER_MS = 4500;
    private static final int MAX_BUFFER_MS = 9000;
    private static final long OPEN_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(12);

    private final long songStartNanos;
    private final Supplier<Float> width;
    private float lastWidth = Float.NaN;
    private final AudioInputStream stream;
    private final AudioFormat format;
    private final int frameSize;
    private final boolean live;

    private final ArrayDeque<byte[]> chunks = new ArrayDeque<>();
    private int headOffset;
    private long bufferedBytes;
    /**
     * chunks 里第一个字节在歌曲中的位置
     */
    private long bufferPosition;
    private boolean ended;
    private volatile boolean closed;

    /**
     * 下一个要交给声音引擎的字节在歌曲中的位置，第一次 read 时才确定
     */
    private long playPosition;
    private boolean started;

    /**
     * @param songStartNanos 本机时钟上，这首歌第 0 毫秒对应的时刻
     * @param width          左右声道分得多开：1 原样，0 合成单声道
     */
    public SyncedAudioStream(URL url, long songStartNanos, Supplier<Float> width) throws UnsupportedAudioFileException, IOException {
        this.songStartNanos = songStartNanos;
        this.width = width;
        // 直播没有“第几分钟”，听当前的就行
        this.live = url.getPath().endsWith(".m3u8");
        Mp3Seek.Opened opened = Mp3Seek.open(url, live ? 0 : elapsedMs());
        this.stream = toPcm(opened.stream());
        this.format = stream.getFormat();
        this.frameSize = format.getFrameSize();
        this.bufferPosition = bytes(opened.startMs());
        Thread.ofVirtual().name("NetMusic-Decoder").start(this::decode);
        awaitStartBuffer();
    }

    private static AudioInputStream toPcm(AudioInputStream source) {
        AudioFormat from = source.getFormat();
        int bits = from.getSampleSizeInBits() == AudioSystem.NOT_SPECIFIED ? 16 : from.getSampleSizeInBits();
        float rate = from.getSampleRate();
        AudioInputStream pcm = AudioSystem.getAudioInputStream(new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, bits,
                from.getChannels(), bits / 8 * from.getChannels(), rate, false), source);
        return AudioSystem.getAudioInputStream(new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, 16,
                2, 4, rate, false), pcm);
    }

    private long elapsedMs() {
        return (System.nanoTime() - songStartNanos) / 1_000_000L;
    }

    private long bytes(long ms) {
        return (long) (ms * (double) format.getFrameRate() / 1000) * frameSize;
    }

    private void decode() {
        byte[] buffer = new byte[(int) bytes(CHUNK_MS)];
        try {
            while (!closed) {
                int read = stream.readNBytes(buffer, 0, buffer.length);
                read -= read % frameSize;
                synchronized (chunks) {
                    if (read <= 0) {
                        break;
                    }
                    chunks.add(java.util.Arrays.copyOf(buffer, read));
                    bufferedBytes += read;
                    dropLate();
                    chunks.notifyAll();
                    while (!closed && bufferedBytes > bytes(MAX_BUFFER_MS)) {
                        chunks.wait(500);
                        dropLate();
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            if (!closed) {
                com.github.tartaricacid.netmusic.NetMusic.LOGGER.warn("Music stream was interrupted: {}", e.getClass().getSimpleName());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (chunks) {
                ended = true;
                chunks.notifyAll();
            }
            try {
                stream.close();
            } catch (IOException | RuntimeException ignored) {
            }
        }
    }

    /**
     * 丢掉已经过去的部分
     */
    private void dropLate() {
        if (live && !started) {
            return;
        }
        long target = started ? playPosition : bytes(Math.max(0, elapsedMs()));
        while (!chunks.isEmpty() && bufferPosition < target) {
            byte[] head = chunks.peek();
            int drop = (int) Math.min(head.length - headOffset, target - bufferPosition);
            advance(head, drop);
        }
    }

    private void advance(byte[] head, int count) {
        headOffset += count;
        bufferPosition += count;
        bufferedBytes -= count;
        if (headOffset >= head.length) {
            chunks.poll();
            headOffset = 0;
        }
    }

    private void awaitStartBuffer() throws IOException {
        long deadline = System.nanoTime() + OPEN_TIMEOUT_NANOS;
        synchronized (chunks) {
            while (!ended && (bufferedBytes < bytes(START_BUFFER_MS))) {
                long left = (deadline - System.nanoTime()) / 1_000_000L;
                if (left <= 0) {
                    // 网太慢就先开始，不够的部分用静音顶着
                    break;
                }
                try {
                    chunks.wait(left);
                } catch (InterruptedException e) {
                    closed = true;
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
            }
            if (chunks.isEmpty()) {
                closed = true;
                throw new IOException("no audio data");
            }
        }
    }

    @Override
    public AudioFormat getFormat() {
        return format;
    }

    @Override
    public ByteBuffer read(int size) {
        size -= size % frameSize;
        if (size <= 0) {
            return null;
        }
        synchronized (chunks) {
            if (!started) {
                started = true;
                // 可以是负数：还没到开始时间，差多少补多少静音
                playPosition = live ? bufferPosition : elapsedMs() < 0 ? -bytes(-elapsedMs()) : bytes(elapsedMs());
            }
            dropLate();
            if (ended && chunks.isEmpty()) {
                return null;
            }
            // 默认全是 0，也就是静音
            ByteBuffer out = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
            int filled = 0;
            while (filled < size) {
                long gap = bufferPosition - playPosition;
                byte[] head = chunks.peek();
                if (head == null) {
                    if (live) {
                        break;
                    }
                    playPosition += size - filled;
                    filled = size;
                } else if (gap > 0) {
                    int silence = (int) Math.min(gap, size - filled);
                    playPosition += silence;
                    filled += silence;
                } else {
                    int count = Math.min(head.length - headOffset, size - filled);
                    out.put(filled, head, headOffset, count);
                    advance(head, count);
                    playPosition += count;
                    filled += count;
                }
            }
            chunks.notifyAll();
            mix(out, size);
            return out.position(0).limit(size);
        }
    }

    /**
     * 一次要取 1 秒，宽度在这一秒里慢慢变过去，免得听出跳变
     */
    private void mix(ByteBuffer out, int size) {
        float to = width.get();
        float from = Float.isNaN(lastWidth) ? to : lastWidth;
        lastWidth = to;
        if (from == 1 && to == 1) {
            return;
        }
        for (int i = 0; i < size; i += 4) {
            float side = from + (to - from) * i / size;
            float left = out.getShort(i);
            float right = out.getShort(i + 2);
            float middle = (left + right) / 2;
            out.putShort(i, (short) (middle + (left - middle) * side));
            out.putShort(i + 2, (short) (middle + (right - middle) * side));
        }
    }

    @Override
    public void close() {
        closed = true;
        synchronized (chunks) {
            chunks.clear();
            chunks.notifyAll();
        }
    }
}
