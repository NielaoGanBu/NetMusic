package com.github.tartaricacid.netmusic.server;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;

/**
 * QQ 音乐的逐字歌词（QRC）：十六进制 → 三重 DES → zlib → XML。
 * 它的 DES 和标准的有几处不同（字节顺序、两个 S 盒数值、轮密钥右半边错一位），所以不能用 javax.crypto。
 */
final class QrcDecoder {
    private static final int MAX_TEXT = 1024 * 1024;
    private static final byte[] KEY = "!@#)(*$%123ZXC!@!@#)(NHL".getBytes(StandardCharsets.US_ASCII);

    // 置换表是 DES 标准（FIPS 46-3）里的
    private static final int[] PC1 = {
            57, 49, 41, 33, 25, 17, 9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35, 27, 19, 11, 3, 60, 52, 44, 36,
            63, 55, 47, 39, 31, 23, 15, 7, 62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 28, 20, 12, 4};
    private static final int[] PC2 = {
            14, 17, 11, 24, 1, 5, 3, 28, 15, 6, 21, 10, 23, 19, 12, 4, 26, 8, 16, 7, 27, 20, 13, 2,
            41, 52, 31, 37, 47, 55, 30, 40, 51, 45, 33, 48, 44, 49, 39, 56, 34, 53, 46, 42, 50, 36, 29, 32};
    private static final int[] P = {
            16, 7, 20, 21, 29, 12, 28, 17, 1, 15, 23, 26, 5, 18, 31, 10,
            2, 8, 24, 14, 32, 27, 3, 9, 19, 13, 30, 6, 22, 11, 4, 25};
    private static final int[] IP = new int[64];
    private static final int[] FP = new int[64];
    /**
     * 每个 S 盒 64 个十六进制数字，按行排。第 2 个盒的第 23 位和第 4 个盒的第 53 位与标准不同
     */
    private static final String[] SBOX = {
            "e4d12fb83a6c59070f74e2d1a6cb953841e8d62bfc973a50fc8249175b3ea06d",
            "f18e6b34972dc05a3d47f28fc01a69b50e7ba4d158c6932fd8a13f42b67c05e9",
            "a09e63f51dc7b428d709346a285ecbf1d6498f30b12c5ae71ad069874fe3b52c",
            "7de3069a1285bc4fd8b56f03472c1ae9a690cb7df13e52843f06aad8945bc72e",
            "2c417ab6853fd0e9eb2c47d150fa3986421bad78f9c5630eb8c71e2d6f09a453",
            "c1af92680d34e75baf427c9561de0b389ef528c3704a1db6432c95fabe17608d",
            "4b2ef08d3c975a61d0b7491ae35c2f8614bdc37eaf6805926bd814a7950fe23c",
            "d2846fb1a93e50c71fd8a374c56b0e927b419ce206adf35821e74a8dfc90356b"};

    static {
        for (int i = 0; i < 64; i++) {
            int row = i / 8;
            IP[i] = (row < 4 ? 58 + row * 2 : 57 + (row - 4) * 2) - i % 8 * 8;
            FP[IP[i] - 1] = i + 1;
        }
    }

    private QrcDecoder() {
    }

    private static final long[][] ROUNDS = {keys(16, true), keys(8, false), keys(0, true)};
    private static final Pattern CONTENT = Pattern.compile("LyricContent\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)$");
    private static final Pattern WORD = Pattern.compile("(.*?)\\((\\d+),(\\d+)\\)");

    private static long permute(long value, int width, int[] table) {
        long result = 0;
        for (int bit : table) {
            result = result << 1 | value >>> (width - bit) & 1;
        }
        return result;
    }

    // 每 4 个字节倒着排
    private static long load(byte[] data, int offset) {
        long value = 0;
        for (int i = 0; i < 8; i++) {
            value = value << 8 | data[offset + (i ^ 3)] & 255;
        }
        return value;
    }

    private static long[] keys(int offset, boolean decrypt) {
        long bits = permute(load(KEY, offset), 64, PC1);
        long left = bits >>> 28;
        long right = bits & 0xFFFFFFF;
        long[] keys = new long[16];
        for (int round = 0; round < 16; round++) {
            int shift = round < 2 || round == 8 || round == 15 ? 1 : 2;
            left = (left << shift | left >>> (28 - shift)) & 0xFFFFFFF;
            right = (right << shift | right >>> (28 - shift)) & 0xFFFFFFF;
            keys[decrypt ? 15 - round : round] = permute(left << 28 | right << 1 & 0xFFFFFFF, 56, PC2);
        }
        return keys;
    }

    private static long des(long block, long[] keys) {
        long mixed = permute(block, 64, IP);
        long left = mixed >>> 32;
        long right = mixed & 0xFFFFFFFFL;
        for (long key : keys) {
            long out = 0;
            for (int box = 0; box < 8; box++) {
                // 扩展置换就是取这 4 位和左右各一位，首尾相接
                int six = 0;
                for (int i = 0; i < 6; i++) {
                    int bit = (box * 4 + i + 31) % 32;
                    six = six << 1 | (int) (right >>> (31 - bit) & 1);
                }
                six ^= (int) (key >>> (42 - box * 6) & 63);
                out = out << 4 | Character.digit(SBOX[box].charAt((six & 32 | (six & 1) << 4) + (six >> 1 & 15)), 16);
            }
            long next = left ^ permute(out, 32, P);
            left = right;
            right = next;
        }
        return permute(right << 32 | left, 64, FP);
    }

    static String decrypt(String hex) throws IOException {
        byte[] data = HexFormat.of().parseHex(hex);
        byte[] plain = new byte[data.length / 8 * 8];
        for (int offset = 0; offset < plain.length; offset += 8) {
            long block = load(data, offset);
            for (long[] keys : ROUNDS) {
                block = des(block, keys);
            }
            for (int i = 0; i < 8; i++) {
                plain[offset + (i ^ 3)] = (byte) (block >>> (56 - i * 8));
            }
        }
        try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(plain))) {
            return new String(in.readNBytes(MAX_TEXT), StandardCharsets.UTF_8);
        }
    }

    /**
     * 转成网易云逐字歌词的写法：[行开始,时长](字开始,时长,0)字(字开始,时长,0)字
     */
    static String toYrc(String xml) {
        Matcher content = CONTENT.matcher(xml);
        String text = content.find() ? QqApi.unescape(content.group(1)) : xml;
        StringBuilder out = new StringBuilder();
        for (String raw : text.split("\\R")) {
            Matcher line = LINE.matcher(raw.trim());
            if (!line.matches()) {
                continue;
            }
            out.append('[').append(line.group(1)).append(',').append(line.group(2)).append(']');
            Matcher word = WORD.matcher(line.group(3));
            while (word.find()) {
                out.append('(').append(word.group(2)).append(',').append(word.group(3)).append(",0)").append(word.group(1));
            }
            out.append('\n');
        }
        return out.toString();
    }
}
