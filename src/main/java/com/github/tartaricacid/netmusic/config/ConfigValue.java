package com.github.tartaricacid.netmusic.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * 一个配置项。替代 Forge Config API Port，玩家不用再多装一个前置模组。
 */
public final class ConfigValue<T> {
    final String key;
    final String comment;
    private final T defaultValue;
    private final Function<JsonElement, T> reader;
    private final UnaryOperator<T> fix;
    private volatile T value;

    ConfigValue(String key, T defaultValue, String comment, Function<JsonElement, T> reader, UnaryOperator<T> fix) {
        this.key = key;
        this.comment = comment;
        this.defaultValue = defaultValue;
        this.reader = reader;
        this.fix = fix;
        this.value = defaultValue;
    }

    public T get() {
        return value;
    }

    public T getDefault() {
        return defaultValue;
    }

    public void set(T newValue) {
        this.value = newValue == null ? defaultValue : fix.apply(newValue);
    }

    void read(JsonElement element) {
        try {
            set(reader.apply(element));
        } catch (RuntimeException e) {
            this.value = defaultValue;
        }
    }

    JsonPrimitive write() {
        return switch (value) {
            case Boolean b -> new JsonPrimitive(b);
            case Number n -> new JsonPrimitive(n);
            case Enum<?> e -> new JsonPrimitive(e.name());
            default -> new JsonPrimitive(value.toString());
        };
    }
}
