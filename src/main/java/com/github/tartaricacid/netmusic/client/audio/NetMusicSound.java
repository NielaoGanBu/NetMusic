package com.github.tartaricacid.netmusic.client.audio;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import com.github.tartaricacid.netmusic.init.InitSounds;
import com.github.tartaricacid.netmusic.network.message.MusicStartMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.EXTSourceRadius;
import org.lwjgl.openal.SOFTSourceSpatialize;

import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.net.URL;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * 唱片机的声音。走近时是有方向的立体声；越走越远，左右声道逐渐合成单声道，方向也逐渐消失，
 * 最后变成音量很低的背景音。
 */
public class NetMusicSound extends AbstractTickableSoundInstance {
    public static final Identifier ERROR_SOUND = Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "sounds/error.ogg");
    /**
     * 从近处范围的这个比例开始往背景音过渡
     */
    private static final float BLEND_START = 0.4f;
    private static final float BACKGROUND_FADE = 32;
    /**
     * 音源的大小。OpenAL 按“离多远和音源多大的比例”决定声音偏到一边多少：比例是 0 时没有方向，
     * 到 1 以后就全挤到一只耳朵里，另一只一点都没有。所以这里不用真实的距离，只借方向，比例自己定
     */
    private static final float SOURCE_RADIUS = 40;
    /**
     * 方向感调到 100% 时的比例，侧对着时两边差 15 分贝左右；默认 60% 时差 4 分贝左右
     */
    private static final float MAX_OFFSET = 0.8f;
    /**
     * 贴着唱片机时没有方向，走开这么多格才完全听得出来
     */
    private static final float DIRECTION_START = 1.5f;
    private static final float DIRECTION_FULL = 9;
    /**
     * 设置页里拖着试听的距离，不在试听时为负数
     */
    private static volatile float preview = -1;

    private final URL songUrl;
    private final Vec3 center;
    private final MusicStartMessage.Range range;
    private final long startNanos;
    private boolean shaped;
    /**
     * 1 是原来的立体声，0 是单声道
     */
    private volatile float width;
    /**
     * 打不开音频，交给 SyncedMusicPlayer 决定要不要重试
     */
    volatile boolean failed;

    NetMusicSound(BlockPos pos, URL songUrl, long startNanos, MusicStartMessage.Range range) {
        super(InitSounds.NET_MUSIC, SoundSource.MASTER, SoundInstance.createUnseededRandom());
        this.songUrl = songUrl;
        this.center = Vec3.atCenterOf(pos);
        this.range = range;
        this.startNanos = startNanos;
        // 音量和方向都自己算
        this.attenuation = Attenuation.NONE;
        place();
        // 从安静处淡入，和正在淡出的那台衔接
        this.volume = 0;
    }

    /**
     * 音量只看自己的滑条和主音量，和原版“唱片机/音符盒”的滑条互不影响
     */
    @Override
    public float getVolume() {
        return super.getVolume() * volumePercent() / 100f;
    }

    /**
     * 还没调过时，沿用原版“唱片机/音符盒”现在的音量，换上新版不会突然变响
     */
    public static int volumePercent() {
        int chosen = GeneralConfig.MUSIC_VOLUME.get();
        return chosen >= 0 ? chosen : Math.round(Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.RECORDS) * 100);
    }

    void end() {
        this.stop();
    }

    /**
     * 已经淡出到听不见
     */
    boolean isSilent() {
        return volume < 0.005f;
    }

    /**
     * @param distance 假装离这么多格来听；负数是不试听了
     */
    public static void preview(float distance) {
        preview = distance;
    }

    private double distance() {
        return preview >= 0 ? preview : Minecraft.getInstance().gameRenderer.mainCamera().position().distanceTo(center);
    }

    private static float smooth(float from, float to, float at) {
        float part = Math.clamp((at - from) / (to - from), 0, 1);
        return part * part * (3 - 2 * part);
    }

    /**
     * 服务器让不让声音传到近处以外。旧版服务器没有背景音
     */
    private static boolean carries(MusicStartMessage.Range range) {
        return range.background() == 0 || range.background() > range.near();
    }

    /**
     * @return 离这么多格时该有多响，0 到 1，不算音量滑条
     */
    public static float volumeAt(float distance, MusicStartMessage.Range range) {
        boolean carries = carries(range);
        SoundCurve curve = SoundCurve.current(range);
        if (!carries && curve.near() > range.near()) {
            // 服务器到这里就不发了，曲线画得再远也要在这之前收完
            curve = curve.withNear(range.near());
        }
        float volume = curve.at(distance, carries && GeneralConfig.BACKGROUND_MUSIC.get());
        return !carries || range.background() == 0 ? volume : volume * Math.clamp((range.background() - distance) / BACKGROUND_FADE, 0, 1);
    }

    private float targetVolume(boolean focused) {
        if (!focused) {
            return 0;
        }
        return volumeAt((float) distance(), range);
    }

    private void place() {
        float distance = (float) distance();
        int near = SoundCurve.current(range).near();
        float blend = smooth(near * BLEND_START, near, distance);
        width = GeneralConfig.ENABLE_STEREO.get() ? 1 - blend : 0;
        // 放在唱片机的方向上，离人多远只看想要多强的方向感
        Vec3 ear = Minecraft.getInstance().gameRenderer.mainCamera().position();
        float strength = MAX_OFFSET * GeneralConfig.MUSIC_DIRECTION.get() / 100f * smooth(DIRECTION_START, DIRECTION_FULL, distance) * (1 - blend);
        Vec3 at = ear.add(center.subtract(ear).normalize().scale(strength * SOURCE_RADIUS));
        x = at.x;
        y = at.y;
        z = at.z;
    }

    @Override
    public boolean canStartSilent() {
        // 音量调到 0 时也照常走，调回来就能接着听
        return true;
    }

    @Override
    public void tick() {
        place();
        volume = Mth.lerp(0.2f, volume, targetVolume(SyncedMusicPlayer.isFocused(this)));
        shape();
        Level world = Minecraft.getInstance().level;
        if (world == null || System.nanoTime() < startNanos || world.getGameTime() % 8 != 0 || distance() >= SoundCurve.current(range).near() || !SyncedMusicPlayer.isFocused(this)) {
            return;
        }
        for (int i = 0; i < 2; i++) {
            RandomSource random = world.getRandom();
            world.addParticle(ParticleTypes.NOTE,
                    center.x - 0.5 + random.nextDouble(),
                    center.y + random.nextDouble() + 1,
                    center.z - 0.5 + random.nextDouble(),
                    random.nextGaussian(), random.nextGaussian(), random.nextInt(3));
        }
    }

    /**
     * OpenAL 默认不给双声道算方向，要单独打开。少了哪个扩展都用普通立体声，不然声音会全挤到一边
     */
    private void shape() {
        if (shaped) {
            return;
        }
        ChannelAccess.ChannelHandle handle = Minecraft.getInstance().getSoundManager().soundEngine.instanceToChannel.get(this);
        if (handle == null) {
            return;
        }
        shaped = true;
        handle.execute(channel -> {
            if (AL.getCapabilities().AL_SOFT_source_spatialize && AL.getCapabilities().AL_EXT_SOURCE_RADIUS) {
                AL10.alSourcef(channel.source, EXTSourceRadius.AL_SOURCE_RADIUS, SOURCE_RADIUS);
                AL10.alSourcei(channel.source, SOFTSourceSpatialize.AL_SOURCE_SPATIALIZE_SOFT, AL10.AL_TRUE);
            }
        });
    }

    @Override
    public CompletableFuture<AudioStream> getAudioStream(SoundBufferLibrary loader, Identifier id, boolean repeatInstantly) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return new SyncedAudioStream(this.songUrl, this.startNanos, () -> this.width);
            } catch (IOException | UnsupportedAudioFileException | RuntimeException e) {
                NetMusic.LOGGER.warn("Failed to open music from {}: {}", songUrl.getHost(), e.toString());
                this.failed = true;
                throw new CompletionException(e);
            }
        }, Util.ioPool());
    }
}
