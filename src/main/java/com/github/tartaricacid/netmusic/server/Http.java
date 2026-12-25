package com.github.tartaricacid.netmusic.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 服务器访问音乐平台用。不自动跟随跳转，免得把账号带到别的网站。
 */
final class Http {
    static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    private Http() {
    }

    static HttpResponse<byte[]> send(HttpRequest.Builder builder) throws IOException {
        return send(builder, 10);
    }

    static HttpResponse<byte[]> send(HttpRequest.Builder builder, int seconds) throws IOException {
        try {
            return CLIENT.send(builder.timeout(Duration.ofSeconds(seconds)).header("User-Agent", USER_AGENT).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    static JsonObject json(HttpRequest.Builder builder) throws IOException {
        HttpResponse<byte[]> response = send(builder);
        try {
            return JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("unexpected response, status " + response.statusCode());
        }
    }

    static HttpRequest.Builder get(String url, String referer, String cookie) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).GET().header("Referer", referer);
        return cookie.isEmpty() ? builder : builder.header("Cookie", cookie);
    }

    static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    static Map<String, String> setCookies(HttpResponse<?> response) {
        Map<String, String> cookies = new HashMap<>();
        for (String line : response.headers().allValues("set-cookie")) {
            String pair = line.split(";", 2)[0];
            int eq = pair.indexOf('=');
            // 同名的空值是在清除旧 cookie，不能盖掉真正的值
            if (eq > 0 && eq < pair.length() - 1) {
                cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        return cookies;
    }
}
