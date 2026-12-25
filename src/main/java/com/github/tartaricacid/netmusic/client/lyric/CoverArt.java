package com.github.tartaricacid.netmusic.client.lyric;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.api.NetWorker;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLConnection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 专辑封面。在后台下载，下好之前和下载失败时都没有
 */
public final class CoverArt {
    private static final int SIZE = 96;
    private static final int MAX_BYTES = 3 * 1024 * 1024;
    private static final int KEEP = 8;
    /**
     * 值为空表示还在下载，或者下载失败，不再重试。只在主线程用
     */
    private static final Map<String, @Nullable CoverArt> COVERS = new LinkedHashMap<>(16, 0.75f, true);

    private final TextureResources texture;
    private final int color;
    private final long sinceNanos = System.nanoTime();

    private CoverArt(TextureResources texture, int color) {
        this.texture = texture;
        this.color = color;
    }

    public TextureResources texture() {
        return texture;
    }

    /**
     * 封面里最鲜明的颜色，调亮到适合发光
     */
    public int color() {
        return color;
    }

    public float ageSeconds() {
        return (System.nanoTime() - sinceNanos) / 1e9f;
    }

    @Nullable
    public static CoverArt get(String url) {
        if (!allowed(url)) {
            return null;
        }
        if (COVERS.containsKey(url)) {
            return COVERS.get(url);
        }
        COVERS.put(url, null);
        trim();
        Util.ioPool().execute(() -> load(url));
        return null;
    }

    private static void trim() {
        var iterator = COVERS.entrySet().iterator();
        while (COVERS.size() > KEEP && iterator.hasNext()) {
            CoverArt old = iterator.next().getValue();
            iterator.remove();
            if (old != null) {
                old.texture.close();
            }
        }
    }

    /**
     * 地址是服务器发来的，只去这两个平台放图片的网站
     */
    private static boolean allowed(String url) {
        if (url.isEmpty()) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return "https".equals(uri.getScheme()) && (host.endsWith(".music.126.net") || host.equals("y.gtimg.cn"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static void load(String url) {
        try {
            URLConnection connection = URI.create(url).toURL().openConnection(NetWorker.getProxyFromConfig());
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(10000);
            byte[] bytes;
            try (InputStream input = connection.getInputStream()) {
                bytes = input.readNBytes(MAX_BYTES);
            }
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
            if (source == null) {
                throw new IOException("not an image");
            }
            BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source, 0, 0, SIZE, SIZE, null);
            graphics.dispose();
            int color = vivid(image);
            Minecraft.getInstance().execute(() -> {
                if (!COVERS.containsKey(url)) {
                    return;
                }
                NativeImage pixels = new NativeImage(SIZE, SIZE, false);
                for (int y = 0; y < SIZE; y++) {
                    for (int x = 0; x < SIZE; x++) {
                        pixels.setPixel(x, y, 0xFF000000 | image.getRGB(x, y));
                    }
                }
                COVERS.put(url, new CoverArt(TextureResources.from2dImage(() -> "netmusic cover", pixels), color));
            });
        } catch (IOException | RuntimeException e) {
            NetMusic.LOGGER.debug("No cover: {}", e.toString());
        }
    }

    /**
     * 把颜色按色相分成 12 份，越鲜艳越亮的像素分量越重，取总分最高的一份
     */
    private static int vivid(BufferedImage image) {
        float[] score = new float[12];
        float[][] sum = new float[12][2];
        float[] hsb = new float[3];
        for (int y = 0; y < SIZE; y += 2) {
            for (int x = 0; x < SIZE; x += 2) {
                int rgb = image.getRGB(x, y);
                Color.RGBtoHSB(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, hsb);
                float weight = hsb[1] * hsb[1] * hsb[2];
                int bin = Math.min((int) (hsb[0] * 12), 11);
                score[bin] += weight;
                sum[bin][0] += hsb[0] * weight;
                sum[bin][1] += hsb[1] * weight;
            }
        }
        int best = 0;
        for (int i = 1; i < 12; i++) {
            best = score[i] > score[best] ? i : best;
        }
        // 黑白封面没有颜色可取，用暖白
        if (score[best] < 12) {
            return 0xFFE9D6;
        }
        return Mth.hsvToRgb(sum[best][0] / score[best], Math.clamp(sum[best][1] / score[best] * 0.8f, 0.3f, 0.62f), 1) & 0xFFFFFF;
    }
}
