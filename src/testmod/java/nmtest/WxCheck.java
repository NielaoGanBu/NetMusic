package nmtest;
import com.github.tartaricacid.netmusic.server.QrLogin;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.net.URI;
import java.net.http.*;
import java.util.function.Consumer;

final class WxCheck {
    static void run(Consumer<String> log) throws Exception {
        var ctor = QrLogin.class.getDeclaredConstructor(QrLogin.Method.class, Consumer.class); ctor.setAccessible(true);
        var login = ctor.newInstance(QrLogin.Method.WECHAT, (Consumer<QrLogin.State>) s -> {});
        var start = QrLogin.class.getDeclaredMethod("startWeChat"); start.setAccessible(true); start.invoke(login);
        var f = QrLogin.class.getDeclaredField("secret"); f.setAccessible(true); String id = (String) f.get(login);
        var img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("https://open.weixin.qq.com/connect/qrcode/" + id)).header("User-Agent", "Mozilla/5.0").build(), HttpResponse.BodyHandlers.ofByteArray()).body()));
        int w = img.getWidth(), h = img.getHeight();
        var text = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w, h, img.getRGB(0, 0, w, h, null, 0, w)))),
                java.util.Map.of(DecodeHintType.TRY_HARDER, true)).getText();
        log.accept("WX official code content = " + text.replace(id, "<id>"));
        var st = QrLogin.class.getDeclaredMethod("weChatState", String.class); st.setAccessible(true);
        for (String c : new String[]{"408", "404", "403", "402", "500", "405", "999"})
            log.accept("WX state " + c + " -> " + st.invoke(login, "window.wx_errcode=" + c + ";window.wx_code='" + (c.equals("405") ? "041fakefakefakefake" : "") + "';"));
        long t = System.currentTimeMillis();
        var poll = QrLogin.class.getDeclaredMethod("pollWeChat"); poll.setAccessible(true);
        log.accept("WX poll -> " + poll.invoke(login) + " after " + (System.currentTimeMillis() - t) + "ms");
    }
}
