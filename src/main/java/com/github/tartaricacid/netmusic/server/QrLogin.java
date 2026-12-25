package com.github.tartaricacid.netmusic.server;

import com.github.tartaricacid.netmusic.NetMusic;
import com.google.gson.JsonObject;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.github.tartaricacid.netmusic.server.AccountStore.number;
import static com.github.tartaricacid.netmusic.server.AccountStore.string;

/**
 * 扫码登录。二维码可以给人看，扫码后拿到的登录状态只留在服务器。
 */
public final class QrLogin {
    private static final int POLL_SECONDS = 2;
    private static final int TIMEOUT_SECONDS = 180;
    private static final Pattern PTUI = Pattern.compile("ptuiCB\\('(\\d+)','[^']*','([^']*)'");
    private static final Pattern CODE = Pattern.compile("[?&]code=([^&]+)");
    private static final String QQ_APP = "716027609";
    private static final String QQ_CLIENT = "100497308";
    private static final String WECHAT_APP = "wx48db31d50e334801";
    private static final Pattern WECHAT_ID = Pattern.compile("/connect/qrcode/([0-9A-Za-z_-]+)");
    private static final Pattern WECHAT_STATE = Pattern.compile("wx_errcode=(\\d+);\\s*window\\.wx_code='([^']*)'");
    static final int WECHAT_TYPE = 1;
    static final int QQ_TYPE = 2;
    private static final QrLogin[] CURRENT = new QrLogin[Provider.values().length];

    public enum State {
        WAITING, SCANNED, OK, EXPIRED, FAILED, BLOCKED;

        public boolean finished() {
            return this != WAITING && this != SCANNED;
        }

        public String langKey() {
            return "gui.netmusic.login." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * 二维码的黑白格子
     */
    public record Code(int size, byte[] bits) {
        public boolean dark(int x, int y) {
            int i = y * size + x;
            return (bits[i >> 3] >> (i & 7) & 1) != 0;
        }

        static Code of(int size, java.util.function.BiPredicate<Integer, Integer> dark) {
            byte[] bits = new byte[(size * size + 7) / 8];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    if (dark.test(x, y)) {
                        int i = y * size + x;
                        bits[i >> 3] |= (byte) (1 << (i & 7));
                    }
                }
            }
            return new Code(size, bits);
        }

        /**
         * 用半格方块字符画出来，给控制台看
         */
        public String toText() {
            StringBuilder text = new StringBuilder();
            for (int y = -2; y < size + 2; y += 2) {
                text.append('\n');
                for (int x = -2; x < size + 2; x++) {
                    boolean top = light(x, y);
                    boolean bottom = light(x, y + 1);
                    text.append(top ? (bottom ? '█' : '▀') : (bottom ? '▄' : ' '));
                }
            }
            return text.toString();
        }

        private boolean light(int x, int y) {
            return x < 0 || y < 0 || x >= size || y >= size || !dark(x, y);
        }
    }

    /**
     * 用哪个 App 扫。QQ 音乐的账号可以是 QQ 的，也可以是微信的
     */
    public enum Method {
        NETEASE("163", Provider.NETEASE), QQ("qq", Provider.QQ), WECHAT("wechat", Provider.QQ);

        public final String id;
        public final Provider provider;

        Method(String id, Provider provider) {
            this.id = id;
            this.provider = provider;
        }

        /**
         * 界面上的提示。微信这句直接发文字，已经装好的客户端不用更新也能显示
         */
        public String hint(State state) {
            if (state == State.BLOCKED) {
                return "网易云要求安全验证，扫码登录不了，请服主改用浏览器登录";
            }
            return this == WECHAT && state == State.WAITING ? "用微信扫码" : state.langKey();
        }
    }

    private final Method method;
    private final Provider provider;
    private final Consumer<State> listener;
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
    private String secret = "";
    private State state = State.WAITING;

    private QrLogin(Method method, Consumer<State> listener) {
        this.method = method;
        this.provider = method.provider;
        this.listener = listener;
    }

    /**
     * 会联网，要在后台线程调用
     */
    public static Code start(Method method, Consumer<State> listener) throws IOException {
        QrLogin login = new QrLogin(method, listener);
        Code code = switch (method) {
            case NETEASE -> login.startNetEase();
            case QQ -> login.startQq();
            case WECHAT -> login.startWeChat();
        };
        synchronized (CURRENT) {
            CURRENT[method.provider.ordinal()] = login;
        }
        login.schedule();
        return code;
    }

    private void schedule() {
        // 微信那边一次要等十几秒才回话，不能占着计时器
        MusicService.TIMER.schedule(() -> Thread.startVirtualThread(this::poll), POLL_SECONDS, TimeUnit.SECONDS);
    }

    private boolean current() {
        synchronized (CURRENT) {
            return CURRENT[provider.ordinal()] == this;
        }
    }

    private void poll() {
        if (!current()) {
            return;
        }
        State next;
        try {
            next = System.nanoTime() > deadline ? State.EXPIRED : switch (method) {
                case NETEASE -> pollNetEase();
                case QQ -> pollQq();
                case WECHAT -> pollWeChat();
            };
        } catch (IOException e) {
            // 偶尔一次网络失败，下次再问
            next = state;
        } catch (RuntimeException e) {
            // 出错信息里可能带着登录数据，只记类型
            NetMusic.LOGGER.error("Music login failed: {}", e.getClass().getSimpleName());
            next = State.FAILED;
        }
        // 等回话的时候可能又重新出了一张码
        if (!current() && next != State.OK) {
            return;
        }
        if (next != state) {
            state = next;
            listener.accept(next);
        }
        if (!next.finished()) {
            schedule();
        }
    }

    // ---------- 网易云 ----------

    private Code startNetEase() throws IOException {
        secret = string(Http.json(Http.get("https://music.163.com/api/login/qrcode/unikey?type=3", "https://music.163.com/", "")), "unikey");
        if (secret.isEmpty()) {
            throw new IOException("no login key");
        }
        return draw("https://music.163.com/login?codekey=" + secret);
    }

    private static Code draw(String text) throws IOException {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, Map.of(EncodeHintType.MARGIN, 0));
            return Code.of(matrix.getWidth(), matrix::get);
        } catch (WriterException e) {
            throw new IOException("could not draw the code");
        }
    }

    private State pollNetEase() throws IOException {
        HttpResponse<byte[]> response = Http.send(Http.get(
                "https://music.163.com/api/login/qrcode/client/login?type=3&key=" + secret, "https://music.163.com/", ""));
        JsonObject json = com.google.gson.JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject();
        int code = (int) number(json, "code");
        switch (code) {
            case 800:
                return State.EXPIRED;
            case 801:
                return State.WAITING;
            case 802:
                return State.SCANNED;
            case 803:
                break;
            case 8821:
                // 平台要求人工验证。这里不去绕过，让服主自己在浏览器里登录
                NetMusic.LOGGER.warn("NetEase asked for a verification, the QR login cannot finish");
                return State.BLOCKED;
            default:
                NetMusic.LOGGER.warn("NetEase login was refused, code {}", code);
                return State.FAILED;
        }
        Map<String, String> cookies = Http.setCookies(response);
        if (!cookies.containsKey("MUSIC_U")) {
            NetMusic.LOGGER.warn("NetEase login succeeded but returned no session");
            return State.FAILED;
        }
        JsonObject account = new JsonObject();
        account.addProperty("cookie", "MUSIC_U=" + cookies.get("MUSIC_U") + "; __csrf=" + cookies.getOrDefault("__csrf", ""));
        return save(() -> AccountStore.put(Provider.NETEASE, account));
    }

    // ---------- QQ 音乐 ----------

    private Code startQq() throws IOException {
        HttpResponse<byte[]> response = Http.send(Http.get("https://xui.ptlogin2.qq.com/ssl/ptqrshow?appid=" + QQ_APP
                + "&e=2&l=M&s=3&d=72&v=4&t=0." + System.nanoTime() + "&daid=383&pt_3rd_aid=" + QQ_CLIENT
                + "&u1=" + Http.encode("https://graph.qq.com/oauth2.0/login_jump"), "https://xui.ptlogin2.qq.com/", ""));
        secret = Http.setCookies(response).getOrDefault("qrsig", "");
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(response.body()));
        if (secret.isEmpty() || image == null) {
            throw new IOException("no QR code");
        }
        return fromImage(image);
    }

    static Code fromImage(BufferedImage image) throws IOException {
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = -1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (dark(image, x, y)) {
                    left = Math.min(left, x);
                    top = Math.min(top, y);
                    right = Math.max(right, x);
                }
            }
        }
        // 左上角定位块的顶边正好 7 格宽
        int run = 0;
        while (right >= 0 && left + run <= right && dark(image, left + run, top)) {
            run++;
        }
        double module = run / 7.0;
        int size = module < 1 ? 0 : (int) Math.round((right - left + 1) / module);
        if (size < 21 || size > 177 || (size - 17) % 4 != 0) {
            throw new IOException("unreadable QR code");
        }
        int x0 = left, y0 = top;
        return Code.of(size, (x, y) -> dark(image, (int) (x0 + (x + 0.5) * module), (int) (y0 + (y + 0.5) * module)));
    }

    private static boolean dark(BufferedImage image, int x, int y) {
        if (x >= image.getWidth() || y >= image.getHeight()) {
            return false;
        }
        int argb = image.getRGB(x, y);
        return (argb >>> 24) > 127 && ((argb >> 16 & 255) + (argb >> 8 & 255) + (argb & 255)) < 384;
    }

    private State pollQq() throws IOException {
        int token = 0;
        for (char c : secret.toCharArray()) {
            token += (token << 5) + c;
        }
        HttpResponse<byte[]> response = Http.send(Http.get("https://xui.ptlogin2.qq.com/ssl/ptqrlogin?u1="
                + Http.encode("https://graph.qq.com/oauth2.0/login_jump") + "&ptqrtoken=" + (token & Integer.MAX_VALUE)
                + "&ptredirect=0&h=1&t=1&g=1&from_ui=1&ptlang=2052&action=0-0-" + System.currentTimeMillis()
                + "&js_ver=25072815&js_type=1&login_sig=&pt_uistyle=40&aid=" + QQ_APP + "&daid=383&pt_3rd_aid=" + QQ_CLIENT,
                "https://xui.ptlogin2.qq.com/", "qrsig=" + secret));
        Matcher matcher = PTUI.matcher(new String(response.body(), StandardCharsets.UTF_8));
        if (!matcher.find()) {
            return state;
        }
        switch (matcher.group(1)) {
            case "66":
                return State.WAITING;
            case "67":
                return State.SCANNED;
            case "65":
                return State.EXPIRED;
            case "0":
                break;
            default:
                NetMusic.LOGGER.warn("QQ login was refused, code {}", matcher.group(1));
                return State.FAILED;
        }
        // 从这里起二维码已经用掉，失败了只能重新扫，不能再当成网络抖动重试
        try {
            return finishQq(matcher.group(2));
        } catch (IOException e) {
            NetMusic.LOGGER.warn("QQ login could not be completed: {}", e.getClass().getSimpleName());
            return State.FAILED;
        }
    }

    private State finishQq(String checkUrl) throws IOException {
        URI check = URI.create(checkUrl);
        if (!"https".equals(check.getScheme()) || check.getHost() == null || !check.getHost().endsWith(".qq.com")) {
            NetMusic.LOGGER.warn("QQ login returned an unexpected address");
            return State.FAILED;
        }
        Map<String, String> cookies = Http.setCookies(Http.send(Http.get(checkUrl, "https://xui.ptlogin2.qq.com/", "")));
        String key = cookies.getOrDefault("p_skey", "");
        if (key.isEmpty()) {
            NetMusic.LOGGER.warn("QQ login step 1 returned no session");
            return State.FAILED;
        }
        StringBuilder cookie = new StringBuilder();
        cookies.forEach((name, value) -> cookie.append(cookie.isEmpty() ? "" : "; ").append(name).append('=').append(value));
        int gtk = 5381;
        for (char c : key.toCharArray()) {
            gtk += (gtk << 5) + c;
        }
        String form = "response_type=code&client_id=" + QQ_CLIENT
                + "&redirect_uri=" + Http.encode("https://y.qq.com/wk_v17/common_login.html?type=QQ&&redirect=")
                + "&scope=get_user_info&state=state&switch=&from_ptlogin=1&src=1&update_auth=1&openapi=1010"
                + "&g_tk=" + (gtk & Integer.MAX_VALUE) + "&auth_time=" + System.currentTimeMillis() / 1000;
        HttpResponse<byte[]> authorized = Http.send(HttpRequest.newBuilder(URI.create("https://graph.qq.com/oauth2.0/authorize"))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Referer", "https://graph.qq.com/")
                .header("Cookie", cookie.toString()).POST(HttpRequest.BodyPublishers.ofString(form)));
        Matcher code = CODE.matcher(authorized.headers().firstValue("location").orElse(""));
        if (!code.find()) {
            NetMusic.LOGGER.warn("QQ login step 2 returned no authorization");
            return State.FAILED;
        }
        JsonObject param = new JsonObject();
        param.addProperty("appid", Integer.parseInt(QQ_CLIENT));
        param.addProperty("code", code.group(1));
        param.addProperty("deviceName", "minecraft");
        param.addProperty("forceRefreshToken", 0);
        param.addProperty("onlyNeedAccessToken", 0);
        return exchange(QQ_TYPE, param);
    }

    /**
     * 拿平台给的一次性授权码换 QQ 音乐的登录状态
     */
    private static State exchange(int loginType, JsonObject param) throws IOException {
        JsonObject comm = new JsonObject();
        comm.addProperty("ct", "19");
        comm.addProperty("cv", "2121");
        comm.addProperty("tmeAppID", "qqmusic");
        comm.addProperty("tmeLoginType", loginType);
        comm.addProperty("authst", "");
        comm.addProperty("uin", "0");
        JsonObject response = QqApi.call(comm, "music.login.LoginServer", "Login", param, "");
        if (number(response, "code") != 0 || !response.has("data")) {
            NetMusic.LOGGER.warn("QQ Music login was refused, code {}", string(response, "code"));
            return State.FAILED;
        }
        return save(() -> QqApi.saveLogin(response.getAsJsonObject("data"), null, loginType));
    }

    // ---------- 用微信登录 QQ 音乐 ----------

    private Code startWeChat() throws IOException {
        HttpResponse<byte[]> page = Http.send(Http.get("https://open.weixin.qq.com/connect/qrconnect?appid=" + WECHAT_APP
                + "&redirect_uri=" + Http.encode("https://y.qq.com/portal/wx_redirect.html?login_type=2&surl=https://y.qq.com/")
                + "&response_type=code&scope=snsapi_login&state=STATE", "https://y.qq.com/", ""));
        Matcher id = WECHAT_ID.matcher(new String(page.body(), StandardCharsets.UTF_8));
        if (!id.find()) {
            throw new IOException("no QR code");
        }
        secret = id.group(1);
        return draw("https://open.weixin.qq.com/connect/confirm?uuid=" + secret);
    }

    private State pollWeChat() throws IOException {
        HttpResponse<byte[]> response = Http.send(Http.get("https://lp.open.weixin.qq.com/connect/l/qrconnect?uuid=" + secret
                + (state == State.SCANNED ? "&last=404" : "") + "&_=" + System.currentTimeMillis(), "https://open.weixin.qq.com/", ""), 35);
        return weChatState(new String(response.body(), StandardCharsets.UTF_8));
    }

    State weChatState(String body) {
        Matcher matcher = WECHAT_STATE.matcher(body);
        if (!matcher.find()) {
            return state;
        }
        switch (matcher.group(1)) {
            case "408":
                return state;
            case "404":
                return State.SCANNED;
            case "403":
                // 在手机上点了取消，同一张码还能再扫
                return State.WAITING;
            case "402", "500":
                return State.EXPIRED;
            case "405":
                break;
            default:
                NetMusic.LOGGER.warn("WeChat login was refused, code {}", matcher.group(1));
                return State.FAILED;
        }
        JsonObject param = new JsonObject();
        param.addProperty("code", matcher.group(2));
        param.addProperty("strAppid", WECHAT_APP);
        // 授权码只能用一次，失败了只能重新扫
        try {
            return exchange(WECHAT_TYPE, param);
        } catch (IOException e) {
            NetMusic.LOGGER.warn("WeChat login could not be completed: {}", e.getClass().getSimpleName());
            return State.FAILED;
        }
    }

    private interface Saver {
        void run() throws IOException;
    }

    private static State save(Saver saver) {
        try {
            saver.run();
            return State.OK;
        } catch (IOException e) {
            NetMusic.LOGGER.error("Could not save the music account: {}", e.getClass().getSimpleName());
            return State.FAILED;
        }
    }
}
