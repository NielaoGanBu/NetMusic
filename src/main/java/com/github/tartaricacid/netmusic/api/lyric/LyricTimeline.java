package com.github.tartaricacid.netmusic.api.lyric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 一首歌的歌词时间轴。只读，跳到哪里都能直接查当时唱到哪一句，拖进度不用重新解析。
 */
public final class LyricTimeline {
    /**
     * 没有逐字时间时，字按这个间隔依次出现
     */
    private static final int REVEAL_MS = 45;
    private static final int TRANSLATION_TOLERANCE_MS = 900;
    private static final int MAX_LINE_MS = 9000;
    private static final Pattern LRC_TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern YRC_LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)$");
    private static final Pattern YRC_WORD = Pattern.compile("\\((\\d+),(\\d+),-?\\d+\\)((?:(?!\\(\\d+,\\d+,-?\\d+\\)).)*)");
    /**
     * “编曲：某某”这类制作名单，还有纯音乐的占位句，都不算歌词
     */
    private static final Pattern CREDIT = Pattern.compile("^(?:[^:：]{0,16}(?:词|曲|编写|制作|监制|混音|母带|录音|音频|和声|合声|吉他|贝斯|鼓|键盘|弦乐|出品|发行|企划|策划|统筹|营销|推广|OP|SP|[Ll]yric|[Cc]ompose|[Pp]roduce|[Aa]rrange)[^:：]{0,16}[:：].*|纯音乐，请欣赏.*)$");

    public record Word(int startMs, int endMs, String text) {
    }

    /**
     * @param timed 每个字的时间是平台给的；否则是估出来的，只适合做出场动画
     */
    public record Line(int startMs, int endMs, String text, List<Word> words, boolean timed, String translation) {
    }

    private record Timed(int ms, String text) {
    }

    private final List<Line> lines;

    private LyricTimeline(List<Line> lines) {
        this.lines = lines;
    }

    public List<Line> lines() {
        return lines;
    }

    /**
     * @return 正在唱第几句；还没开始唱时为 -1
     */
    public int indexAt(long ms) {
        int low = 0;
        int high = lines.size() - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (lines.get(middle).startMs <= ms) {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return high;
    }

    /**
     * @param json 网易云格式，优先用里面的逐字歌词
     */
    public static LyricTimeline parse(String json) {
        if (json.isBlank()) {
            return new LyricTimeline(List.of());
        }
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        List<Timed> translations = parseLrc(text(root, "tlyric"));
        List<Line> lines = parseYrc(text(root, "yrc"), translations);
        if (lines.isEmpty()) {
            lines = fromLrc(parseLrc(text(root, "lrc")), translations);
        }
        return new LyricTimeline(List.copyOf(lines));
    }

    private static String text(JsonObject root, String key) {
        if (root.has(key) && root.get(key).isJsonObject()) {
            JsonObject part = root.getAsJsonObject(key);
            if (part.has("lyric") && part.get("lyric").isJsonPrimitive()) {
                return part.get("lyric").getAsString();
            }
        }
        return "";
    }

    private static List<Line> parseYrc(String text, List<Timed> translations) {
        List<Line> lines = new ArrayList<>();
        for (String raw : text.split("\n")) {
            Matcher line = YRC_LINE.matcher(raw.trim());
            if (!line.matches()) {
                continue;
            }
            List<Word> words = new ArrayList<>();
            StringBuilder whole = new StringBuilder();
            Matcher word = YRC_WORD.matcher(line.group(3));
            while (word.find()) {
                int start = number(word.group(1));
                words.add(new Word(start, start + number(word.group(2)), word.group(3)));
                whole.append(word.group(3));
            }
            if (whole.toString().isBlank() || CREDIT.matcher(whole).matches()) {
                continue;
            }
            int start = Math.min(number(line.group(1)), words.getFirst().startMs);
            int end = Math.max(start + number(line.group(2)), words.getLast().endMs);
            lines.add(new Line(start, end, whole.toString().strip(), List.copyOf(words), true, translationAt(translations, start)));
        }
        lines.sort(Comparator.comparingInt(Line::startMs));
        return lines;
    }

    private static List<Line> fromLrc(List<Timed> source, List<Timed> translations) {
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < source.size(); i++) {
            Timed line = source.get(i);
            // 空行只表示上一句唱完了
            if (line.text.isEmpty() || CREDIT.matcher(line.text).matches()) {
                continue;
            }
            int next = i + 1 < source.size() ? source.get(i + 1).ms : Integer.MAX_VALUE;
            int end = Math.min(next, line.ms + MAX_LINE_MS);
            lines.add(new Line(line.ms, end, line.text, reveal(line.text, line.ms), false, translationAt(translations, line.ms)));
        }
        return lines;
    }

    /**
     * 汉字、假名一个一个出，拉丁字母按单词出
     */
    private static List<Word> reveal(String text, int startMs) {
        List<Word> words = new ArrayList<>();
        StringBuilder part = new StringBuilder();
        int at = startMs;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            part.appendCodePoint(c);
            i += Character.charCount(c);
            boolean last = i >= text.length();
            boolean letter = c < 0x2E80 && c != ' ';
            if (last || !letter || text.codePointAt(i) >= 0x2E80) {
                words.add(new Word(at, at + REVEAL_MS, part.toString()));
                at += REVEAL_MS;
                part.setLength(0);
            }
        }
        return List.copyOf(words);
    }

    private static List<Timed> parseLrc(String text) {
        List<Timed> lines = new ArrayList<>();
        for (String raw : text.split("\n")) {
            Matcher tag = LRC_TAG.matcher(raw.trim());
            List<Integer> times = new ArrayList<>();
            int end = 0;
            // 副歌常把几个时间写在同一行前面
            while (tag.find() && tag.start() == end) {
                String fraction = tag.group(3) == null ? "0" : tag.group(3);
                int ms = number((fraction + "00").substring(0, 3));
                times.add((number(tag.group(1)) * 60 + number(tag.group(2))) * 1000 + ms);
                end = tag.end();
            }
            String content = raw.trim().substring(end).strip();
            // QQ 音乐用 // 表示这句没有翻译
            times.forEach(ms -> lines.add(new Timed(ms, content.equals("//") ? "" : content)));
        }
        lines.sort(Comparator.comparingInt(Timed::ms));
        return lines;
    }

    private static String translationAt(List<Timed> translations, int ms) {
        Timed best = null;
        for (Timed each : translations) {
            if (best == null || Math.abs(each.ms - ms) < Math.abs(best.ms - ms)) {
                best = each;
            }
        }
        return best != null && Math.abs(best.ms - ms) <= TRANSLATION_TOLERANCE_MS ? best.text : "";
    }

    private static int number(String digits) {
        return (int) Math.min(Long.parseLong(digits), Integer.MAX_VALUE / 4);
    }
}
