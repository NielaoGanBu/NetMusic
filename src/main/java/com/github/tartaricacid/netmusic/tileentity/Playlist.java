package com.github.tartaricacid.netmusic.tileentity;

import com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 唱片机里的歌单，以及下一首放什么。
 * 每首歌有个编号，几个人同时改歌单时按编号找，不会删错。
 */
public final class Playlist {
    public static final int MAX_SONGS = 200;
    private static final int MAX_HISTORY = 100;

    public enum Mode {
        SEQUENCE("sequence"), LOOP("loop"), SINGLE("single"), SHUFFLE("shuffle");

        public final String id;

        Mode(String id) {
            this.id = id;
        }

        public Mode next() {
            return values()[(ordinal() + 1) % values().length];
        }

        public static Mode byId(String id) {
            for (Mode mode : values()) {
                if (mode.id.equals(id)) {
                    return mode;
                }
            }
            return SEQUENCE;
        }
    }

    public record Entry(int id, SongInfo song) {
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Set<Integer> shuffled = new HashSet<>();
    private final Deque<Integer> history = new ArrayDeque<>();
    private int lastId;
    private int current;
    private Mode mode = Mode.SEQUENCE;

    public List<Entry> entries() {
        return Collections.unmodifiableList(entries);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public Mode mode() {
        return mode;
    }

    void setMode(Mode mode) {
        this.mode = mode;
        shuffled.clear();
    }

    /**
     * @return 满了则为空
     */
    @Nullable
    Entry add(SongInfo song) {
        if (entries.size() >= MAX_SONGS) {
            return null;
        }
        Entry entry = new Entry(++lastId, song.clone());
        entries.add(entry);
        if (current == 0) {
            current = entry.id;
        }
        return entry;
    }

    private int index(int id) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id == id) {
                return i;
            }
        }
        return -1;
    }

    @Nullable
    Entry find(SongInfo song) {
        return entries.stream().filter(entry -> entry.song.equals(song)).findFirst().orElse(null);
    }

    @Nullable
    Entry current() {
        int index = index(current);
        return index < 0 ? null : entries.get(index);
    }

    int currentIndex() {
        return index(current);
    }

    @Nullable
    Entry select(int id) {
        int index = index(id);
        if (index < 0) {
            return null;
        }
        if (current != id && current != 0) {
            history.push(current);
            if (history.size() > MAX_HISTORY) {
                history.removeLast();
            }
        }
        current = id;
        return entries.get(index);
    }

    /**
     * 删掉的是当前这首时，当前位置顺延到后面一首
     */
    boolean remove(int id) {
        int index = index(id);
        if (index < 0) {
            return false;
        }
        entries.remove(index);
        history.removeIf(old -> old == id);
        shuffled.remove(id);
        if (id == current) {
            current = entries.isEmpty() ? 0 : entries.get(index % entries.size()).id;
        }
        return true;
    }

    void clear() {
        entries.clear();
        shuffled.clear();
        history.clear();
        current = 0;
    }

    boolean move(int id, int offset) {
        int from = index(id);
        int to = from + offset;
        if (from < 0 || to < 0 || to >= entries.size()) {
            return false;
        }
        entries.add(to, entries.remove(from));
        return true;
    }

    /**
     * @param auto 这首自然放完了；否则是有人按了下一首
     * @return 顺序播放放到头时为空
     */
    @Nullable
    Entry next(boolean auto) {
        if (entries.isEmpty()) {
            return null;
        }
        int index = index(current);
        if (auto && mode == Mode.SINGLE) {
            return entries.get(Math.max(index, 0));
        }
        if (mode == Mode.SHUFFLE) {
            return select(random().id);
        }
        if (index + 1 >= entries.size()) {
            if (auto && mode == Mode.SEQUENCE) {
                // 下次按播放从头开始
                current = entries.getFirst().id;
                return null;
            }
            index = -1;
        }
        return select(entries.get(index + 1).id);
    }

    /**
     * 一轮里每首只放一次，放完再重新洗
     */
    private Entry random() {
        shuffled.add(current);
        List<Entry> left = entries.stream().filter(entry -> !shuffled.contains(entry.id)).toList();
        if (left.isEmpty()) {
            shuffled.clear();
            left = entries.size() == 1 ? entries : entries.stream().filter(entry -> entry.id != current).toList();
        }
        Entry pick = left.get(ThreadLocalRandom.current().nextInt(left.size()));
        shuffled.add(pick.id);
        return pick;
    }

    @Nullable
    Entry previous() {
        if (entries.isEmpty()) {
            return null;
        }
        if (mode == Mode.SHUFFLE) {
            while (!history.isEmpty()) {
                int id = history.pop();
                if (index(id) >= 0) {
                    current = id;
                    return current();
                }
            }
            return current();
        }
        int index = index(current);
        return select(entries.get((Math.max(index, 0) - 1 + entries.size()) % entries.size()).id);
    }

    void load(List<SongInfo> songs, int currentIndex, Mode mode) {
        clear();
        this.mode = mode;
        songs.forEach(this::add);
        if (currentIndex >= 0 && currentIndex < entries.size()) {
            current = entries.get(currentIndex).id;
        }
    }

    List<SongInfo> songs() {
        return entries.stream().map(Entry::song).toList();
    }
}
