package com.github.tartaricacid.netmusic.server;

import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 记住最近问过平台的东西，少发重复请求
 */
final class Recent<T> {
    private record Kept<T>(T value, long untilNanos) {
    }

    private final long keepNanos;
    private final Map<String, Kept<T>> map;

    Recent(int size, int minutes) {
        this.keepNanos = minutes * 60_000_000_000L;
        this.map = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Kept<T>> eldest) {
                return size() > size;
            }
        };
    }

    @Nullable
    synchronized T get(String key) {
        Kept<T> kept = map.get(key);
        return kept != null && System.nanoTime() - kept.untilNanos < 0 ? kept.value : null;
    }

    synchronized void put(String key, T value) {
        map.put(key, new Kept<>(value, System.nanoTime() + keepNanos));
    }
}
