package com.github.tartaricacid.netmusic.server;

import com.github.tartaricacid.netmusic.NetMusic;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * 音乐账号，只存在服务器的 config/netmusic-accounts.json。
 * 内容等同于登录状态：不发给任何客户端，也不写日志。
 */
public final class AccountStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static JsonObject data = new JsonObject();

    private AccountStore() {
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("netmusic-accounts.json");
    }

    public static synchronized void load() {
        data = new JsonObject();
        if (!Files.isRegularFile(file())) {
            return;
        }
        try {
            restrict(file());
            data = JsonParser.parseString(Files.readString(file())).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            // 解析错误的信息里可能带着文件内容，只记类型
            NetMusic.LOGGER.error("Failed to read music accounts: {}", e.getClass().getSimpleName());
        }
    }

    @Nullable
    public static synchronized JsonObject get(Provider provider) {
        return data.has(provider.id) && data.get(provider.id).isJsonObject()
                ? data.getAsJsonObject(provider.id).deepCopy() : null;
    }

    public static synchronized void put(Provider provider, JsonObject account) throws IOException {
        data.add(provider.id, account.deepCopy());
        save();
    }

    public static synchronized boolean remove(Provider provider) throws IOException {
        boolean had = data.remove(provider.id) != null;
        if (had) {
            save();
        }
        return had;
    }

    private static void save() throws IOException {
        Path file = file();
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.deleteIfExists(temp);
        Files.createFile(temp);
        restrict(temp);
        Files.writeString(temp, GSON.toJson(data));
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void restrict(Path path) throws IOException {
        if (path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
        }
    }

    static String string(@Nullable JsonObject object, String key) {
        return object != null && object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    static long number(@Nullable JsonObject object, String key) {
        try {
            String value = string(object, key);
            return value.isEmpty() ? 0 : Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
