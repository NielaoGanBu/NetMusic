package nmtest;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.slf4j.LoggerFactory;

import java.nio.file.*;

/** 每个 tick 看一眼 steps 文件，执行里面的一行一步 */
public class ClientScript implements ClientModInitializer {
    static final int LEFT = Integer.getInteger("nmtest.left", 1);
    // 转身测试：下一句开始前 lead 毫秒开始转 degrees 度、花 ms 毫秒；每隔 40 毫秒记一次、按 shots 截图
    static float[] turn; static long turnStart; static float turnFrom; static int turnShot; static int turnBase; static int seen = -2;
    static void frame() {
        if (turn == null) return;
        var mc = Minecraft.getInstance();
        long now = System.nanoTime();
        if (turnStart == 0) {
            var tr = com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.forLyrics();
            if (tr == null) return;
            var lines = tr.lyric().lines(); long e = tr.elapsedMs(); int i = tr.lyric().indexAt(e) + 1;
            if (i >= lines.size()) return;
            long until = lines.get(i).startMs() - e;
            if (until > turn[0] || until < turn[0] - 60) return;
            turnStart = now; turnFrom = mc.player.getYRot(); turnShot = 0;
            log("TURN line=" + lines.get(i).words().stream().map(w -> w.text()).reduce("", String::concat));
        }
        float ms = (now - turnStart) / 1e6f; double u = Math.clamp(ms / turn[2], 0, 1);
        mc.player.setYRot(turnFrom + (float) (turn[1] * (10*u*u*u - 15*u*u*u*u + 6*u*u*u*u*u)));
        int[] at = {120, 240, 360, 480, 700, 1100};
        if (turnShot < at.length && ms > (turn[0] > 1000 ? 0 : turn[0]) + at[turnShot]) Screenshot.grab(mc.gameDirectory, name + turnShot++ + ".png", mc.gameRenderer.mainRenderTarget(), 1, c -> {});
        if (turnShot >= at.length) { turn = null; turnStart = 0; }
    }
    static int watch;
    static Object field(Object of, Class<?> type, String name) throws ReflectiveOperationException {
        var f = type.getDeclaredField(name); f.setAccessible(true); return f.get(of);
    }
    static void spots(Minecraft mc) {
        try {
            for (Object o : (java.util.List<?>) field(null, com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics.class, "SHOWN")) {
                var at = (net.minecraft.world.phys.Vec3) field(o, o.getClass(), "at");
                var under = net.minecraft.core.BlockPos.containing(at.x, at.y - 0.5, at.z);
                log(String.format("SPOT #%x at=%.3f,%.3f,%.3f face=%.1f lean=%.1f dist=%.1f hidden=%s under=%s eye=%.1f,%.1f,%.1f view=%.0f,%.0f", System.identityHashCode(o), at.x, at.y, at.z,
                        (Float) field(o, o.getClass(), "faceYaw"), (Float) field(o, o.getClass(), "facePitch"), (Float) field(o, o.getClass(), "distance"), field(o, o.getClass(), "hidden"),
                        mc.level.getBlockState(under).getBlock().getDescriptionId(), mc.player.getEyePosition().x, mc.player.getEyePosition().y, mc.player.getEyePosition().z, mc.player.getYRot(), mc.player.getXRot()));
            }
        } catch (ReflectiveOperationException e) { log("SPOT failed " + e); }
    }
    // 移动测试：按住前进、疾跑、跳，或者用鞘翅加烟花飞，每帧记下歌词离人多远、偏多少
    static boolean forward, sprint, jump, glide; static float yawRate; static int ticks, rocketEvery = 25;
    static java.io.PrintWriter csv; static long csvStart;
    static void drive(Minecraft mc) {
        if (forward || sprint || jump) { mc.options.keyUp.setDown(forward); mc.options.keySprint.setDown(sprint); mc.options.keyJump.setDown(jump); }
        if (mc.player == null || !glide) return;
        ticks++;
        if (!mc.player.isFallFlying()) {
            if (!mc.player.onGround()) {
                mc.player.getAbilities().flying = false;
                mc.player.connection.send(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(mc.player, net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
                mc.player.startFallFlying();
            }
        } else if (rocketEvery > 0 && ticks % rocketEvery == 0) mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
    }
    static long lastTurn;
    static void measure(Minecraft mc) {
        long now = System.nanoTime();
        if (yawRate != 0 && mc.player != null) mc.player.setYRot(mc.player.getYRot() + yawRate * Math.min((now - lastTurn) / 1e9f, 0.1f));
        lastTurn = now;
        if (csv == null) return;
        try {
            var shown = (java.util.List<?>) field(null, com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics.class, "SHOWN");
            var tr = com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.forLyrics();
            if (shown.isEmpty() || tr == null) return;
            Object o = shown.getLast(); var c = o.getClass();
            var glyphs = (java.util.List<?>) field(o, c, "glyphs"); int last = 0;
            for (Object g : glyphs) last = Math.max(last, (Integer) field(g, g.getClass(), "atMs"));
            var at = (net.minecraft.world.phys.Vec3) field(o, c, "at"); var cam = mc.gameRenderer.mainCamera();
            var off = at.subtract(cam.position());
            float scale = (Float) field(o, c, "scalePerBlock") * (Float) field(o, c, "distance") * (Float) field(o, c, "shrink");
            double side = net.minecraft.util.Mth.wrapDegrees(Math.toDegrees(Math.atan2(-off.x, off.z)) - cam.yRot());
            double half = Math.tan(Math.toRadians((Float) field(o, c, "halfAngle"))) * scale / (Float) field(o, c, "scalePerBlock");
            var v = mc.player.getDeltaMovement();
            // 离字面还有多远（负数是已经穿过去），穿过去时离字的正中偏了多少，和半句宽比一比
            boolean ground = (Boolean) field(o, c, "ground"); float faceYaw = (Float) field(o, c, "faceYaw"), facePitch = (Float) field(o, c, "facePitch");
            var normal = net.minecraft.world.phys.Vec3.directionFromRotation(facePitch, faceYaw);
            var mid = ground ? off.subtract(net.minecraft.world.phys.Vec3.directionFromRotation(facePitch + 90, faceYaw).scale((Float) field(o, c, "height") * scale / 2)) : off;
            double plane = mid.dot(normal);
            csv.printf("%d,%x,%d,%d,%.2f,%.1f,%.1f,%.2f,%.2f,%s,%.3f,%.3f,%.3f,%.1f,%d,%.2f,%.2f,%.2f,%d,%s%n", (now - csvStart) / 1000, System.identityHashCode(o), tr.elapsedMs(), last, off.length(), side,
                    Math.toDegrees(Math.atan2(half, Math.max(off.length(), 0.01))), scale * 900 / off.length(), v.length() * 20, field(o, c, "hidden"), at.x, at.y, at.z, cam.xRot(), mc.getFps(),
                    plane, mid.subtract(normal.scale(plane)).length(), half, field(o, c, "sungMs"), field(o, c, "flight"));
        } catch (ReflectiveOperationException e) { log("CSV failed " + e); csv = null; }
    }
    static double[] fly;
    static int[] burst; static String name = "b";
    static void log(String s) { LoggerFactory.getLogger("nmtest").info("CLIENT {} at {}", s, System.currentTimeMillis()); }

    @Override
    public void onInitializeClient() {
        long limit = System.nanoTime() + 1_000_000_000L * Long.getLong("nmtest.seconds", 420);
        boolean[] in = {false};
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(c -> { frame(); measure(Minecraft.getInstance()); });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (System.nanoTime() > limit) mc.stop();
            if (!in[0] && mc.player != null) { in[0] = true; mc.options.pauseOnLostFocus = false; log("joined"); }
            if (burst != null && burst[1]++ % burst[2] == 0) {
                Screenshot.grab(mc.gameDirectory, name + burst[1] / burst[2] + ".png", mc.gameRenderer.mainRenderTarget(), 1, c -> {});
                if (--burst[0] <= 0) burst = null;
            }
            if (fly != null && mc.player != null) {
                mc.player.getAbilities().flying = true;
                mc.player.setDeltaMovement(fly[0], 0, fly[1]);
                if (--fly[2] <= 0) fly = null;
            }
            drive(mc);
            if (watch > 0) { watch--; spots(mc); }
            Path f = Path.of("steps");
            if (!Files.exists(f)) return;
            try {
                String[] lines = Files.readString(f).split("\n");
                Files.delete(f);
                for (String line : lines) if (!line.isBlank()) step(mc, line.trim());
            } catch (Exception e) { log("step failed " + e); }
        });
    }

    @SuppressWarnings("unchecked")
    static void step(Minecraft mc, String line) throws ReflectiveOperationException {
        String[] a = line.split(" ", 2);
        var screen = mc.gui.screen();
        switch (a[0]) {
            case "type" -> { for (var w : screen.children()) if (w instanceof EditBox e) e.setValue(a[1]); }
            case "press" -> { for (var w : java.util.List.copyOf(screen.children())) if (w instanceof Button b && b.getMessage().getString().equals(a[1])) b.onPress(new MouseButtonInfo(LEFT, 0)); }
            case "click" -> {
                String[] p = a[1].split(" ");
                double x = screen.width / 2.0 + Double.parseDouble(p[0]), y = screen.height / 2.0 + Double.parseDouble(p[1]);
                screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(LEFT, 0)), false);
            }
            case "drag" -> {
                String[] p = a[1].split(" ");
                double cx = screen.width / 2.0, cy = screen.height / 2.0;
                var b = new MouseButtonInfo(LEFT, 0);
                double x1 = cx + Double.parseDouble(p[0]), y = cy + Double.parseDouble(p[1]), x2 = cx + Double.parseDouble(p[2]);
                screen.mouseClicked(new MouseButtonEvent(x1, y, b), false);
                for (int i = 1; i <= 5; i++) screen.mouseDragged(new MouseButtonEvent(x1 + (x2 - x1) * i / 5, y, b), (x2 - x1) / 5, 0);
                if (p.length < 4) screen.mouseReleased(new MouseButtonEvent(x2, y, b));
            }
            case "dragxy" -> {
                String[] p = a[1].split(" ");
                double cx = screen.width / 2.0, cy = screen.height / 2.0;
                var b = new MouseButtonInfo(LEFT, 0);
                double dx = Double.parseDouble(p[0]), dy = Double.parseDouble(p[1]);
                screen.mouseClicked(new MouseButtonEvent(cx, cy - 60, b), false);
                for (int i = 1; i <= 5; i++) screen.mouseDragged(new MouseButtonEvent(cx + dx * i / 5, cy - 60 + dy * i / 5, b), dx / 5, dy / 5);
                screen.mouseReleased(new MouseButtonEvent(cx + dx, cy - 60 + dy, b));
            }
            case "turnat" -> { String[] p = a[1].split(" "); turn = new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])}; }
            case "fly" -> { String[] p = a[1].split(" "); fly = new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2])}; }
            case "wheel" -> screen.mouseScrolled(screen.width / 2.0, 20, 0, Double.parseDouble(a[1]));
            case "burst" -> burst = new int[]{Integer.parseInt(a[1].split(" ")[1]), 0, Integer.parseInt(a[1].split(" ")[2])};
            case "burstname" -> name = a[1];
            case "use" -> mc.gameMode.useItemOn(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(
                    net.minecraft.world.phys.Vec3.atCenterOf(pos(a[1])), net.minecraft.core.Direction.UP, pos(a[1]), false));
            case "slot" -> mc.gameMode.handleContainerInput(mc.player.containerMenu.containerId, Integer.parseInt(a[1]), 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE, mc.player);
            case "close" -> mc.player.closeContainer();
            case "reload" -> mc.reloadResourcePacks();
            case "who" -> {
                var n = com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.nearby();
                StringBuilder b = new StringBuilder("focus=" + (n == null ? "-" : n.songName()));
                for (var t : mc.getSoundManager().soundEngine.tickingSounds) if (t instanceof com.github.tartaricacid.netmusic.client.audio.NetMusicSound m) b.append(String.format(" [x=%.0f vol=%.2f]", m.getX(), m.getVolume()));
                log("WHO " + b);
            }
            case "vol" -> {
                for (var e : mc.getSoundManager().soundEngine.instanceToChannel.entrySet()) if (e.getKey() instanceof com.github.tartaricacid.netmusic.client.audio.NetMusicSound m) {
                    float v = m.getVolume() * mc.options.getFinalSoundSourceVolume(m.getSource());
                    e.getValue().execute(c -> log(String.format("VOL calc=%.3f openal=%.3f", v, org.lwjgl.openal.AL10.alGetSourcef(c.source, org.lwjgl.openal.AL10.AL_GAIN))));
                }
            }
            case "records" -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.RECORDS).set(Double.parseDouble(a[1]));
            // 假装开着光影包，走简化画法
            case "simple" -> {
                var u = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); u.setAccessible(true); var unsafe = (sun.misc.Unsafe) u.get(null);
                var f = Class.forName("com.github.tartaricacid.netmusic.client.lyric.LyricGlow").getDeclaredField("SHADER_PACK");
                java.util.function.BooleanSupplier on = () -> a[1].equals("on");
                unsafe.putObject(unsafe.staticFieldBase(f), unsafe.staticFieldOffset(f), on);
            }
            case "free" -> { mc.options.framerateLimit().set(260); mc.options.enableVsync().set(false); mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED); }
            case "fps" -> log("FPS " + mc.getFps());
            // 每个 tick 记一次地上的歌词在哪，确认放下之后没动过
            case "watch" -> watch = Integer.parseInt(a[1]);
            case "ground" -> { com.github.tartaricacid.netmusic.config.GeneralConfig.LYRIC_GROUND.set(a[1].equals("on")); com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics.refresh(); }
            case "set" -> { String[] p = a[1].split(" ", 2); try { @SuppressWarnings("unchecked") var v = (com.github.tartaricacid.netmusic.config.ConfigValue<Object>) com.github.tartaricacid.netmusic.config.GeneralConfig.class.getField(p[0]).get(null);
                Object d = v.getDefault(); String t = p.length > 1 ? p[1] : ""; v.set(d instanceof Boolean ? (Object) Boolean.valueOf(t) : d instanceof Integer ? (Object) Integer.valueOf(t) : t); com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics.refresh(); } catch (ReflectiveOperationException e) { log("step failed " + e); } }
            case "effect" -> { com.github.tartaricacid.netmusic.config.GeneralConfig.LYRIC_EFFECT.set(a[1]); com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics.refresh(); }
            case "bench" -> {
                try {
                    var shown = (java.util.List<?>) field(null, com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics.class, "SHOWN");
                    if (shown.isEmpty()) { log("BENCH none"); break; }
                    Object o = shown.getLast();
                    var m = com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics.class.getDeclaredMethod("settle", o.getClass(), net.minecraft.client.Camera.class);
                    m.setAccessible(true);
                    StringBuilder b = new StringBuilder();
                    for (int i = 0; i < 12; i++) { long t = System.nanoTime(); m.invoke(null, o, mc.gameRenderer.mainCamera()); b.append(String.format(" %.2f", (System.nanoTime() - t) / 1e6)); }
                    log("BENCH ms" + b);
                } catch (ReflectiveOperationException e) { log("BENCH failed " + e); }
            }
            case "floorbench" -> { // 字数：在人脚下建一片地面光，量建一次、每刻检查、每帧画要多久
                try {
                    int n = Integer.parseInt(a[1]); var eye = mc.player.position(); var lights = new java.util.ArrayList<net.minecraft.world.phys.Vec3>();
                    for (int i = 0; i < n; i++) lights.add(eye.add((i - n / 2.0) * 0.5, 1.5, 0));
                    var type = Class.forName("com.github.tartaricacid.netmusic.client.lyric.LyricFloor"); var make = type.getDeclaredConstructors()[0]; make.setAccessible(true);
                    var pool = type.getDeclaredMethod("pool", com.mojang.blaze3d.vertex.VertexConsumer.class, org.joml.Vector3f.class, float[].class, int.class); pool.setAccessible(true);
                    float[] on = new float[n]; java.util.Arrays.fill(on, 1.5f); int points = 0;
                    var bytes = new com.mojang.blaze3d.vertex.ByteBufferBuilder(1 << 22);
                    java.lang.reflect.Method rest = null; var w = new java.util.ArrayList<Double>(); java.lang.reflect.Method look = null; try { look = type.getDeclaredMethod("look"); look.setAccessible(true); rest = type.getDeclaredMethod("weigh", long.class); rest.setAccessible(true); } catch (NoSuchMethodException e) { }
                    var b = new java.util.ArrayList<Double>(); var c = new java.util.ArrayList<Double>(); var d = new java.util.ArrayList<Double>();
                    for (int i = 0; i < 40; i++) {
                        long t = System.nanoTime(); Object floor = make.newInstance(mc.level, eye.add(0, 1, 0), new net.minecraft.world.phys.Vec3(0, 0, -1), n * 0.25f, lights, 0.5f); b.add((System.nanoTime() - t) / 1e6);
                        t = System.nanoTime(); if (rest != null) rest.invoke(floor, Long.MAX_VALUE); w.add((System.nanoTime() - t) / 1e6);
                        if (look != null) { t = System.nanoTime(); look.invoke(floor); c.add((System.nanoTime() - t) / 1e6); }
                        var out = new com.mojang.blaze3d.vertex.BufferBuilder(bytes, com.mojang.renderpearl.api.pipeline.PrimitiveTopology.QUADS, com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR);
                        t = System.nanoTime(); pool.invoke(floor, out, new org.joml.Vector3f(0, -2.6f, 4), on, 0xFFCCAA); d.add((System.nanoTime() - t) / 1e6);
                        try (var mesh = out.build()) { points = mesh == null ? 0 : mesh.drawState().vertexCount(); }
                    }
                    double first = b.getFirst(); for (var l : java.util.List.of(b, c, d, w)) java.util.Collections.sort(l);
                    log(String.format("FLOOR %d glyphs build first %.2f median %.2f max %.2f | spread %.2f | look %.3f | pool %.2f ms, %d points", n, first, b.get(20), b.get(39), w.get(20), c.isEmpty() ? 0 : c.get(20), d.get(20), points)); bytes.close();
                } catch (ReflectiveOperationException e) { log("FLOOR failed " + e); }
            }
            case "look" -> { String[] p = a[1].split(" "); mc.player.setYRot(Float.parseFloat(p[0])); mc.player.setXRot(Float.parseFloat(p[1])); }
            case "song" -> { try {
                com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.start(new com.github.tartaricacid.netmusic.network.message.MusicStartMessage(new net.minecraft.core.BlockPos(0, 230, 0), (int) (System.nanoTime() >> 20) & 0xFFFFFF,
                        "http://127.0.0.1:8399/silence.mp3", "test", 600000, 0, Files.readString(Path.of(a[1])), "", new com.github.tartaricacid.netmusic.network.message.MusicStartMessage.Range(64, 0)));
            } catch (java.io.IOException e) { log("song failed " + e); } }
            // 说明里的截图用：demo x y z 从第几毫秒开始。歌词在 demo.json，封面在 cover.png，都是自己编的
            case "demo" -> { String[] p = a[1].split(" "); demo(new net.minecraft.core.BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])), Integer.parseInt(p[3])); }
            case "playlist" -> { String[] p = a[1].split(" "); playlist(new net.minecraft.core.BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]))); }
            case "results" -> com.github.tartaricacid.netmusic.client.gui.MusicPlayerScreen.onSearch(new com.github.tartaricacid.netmusic.network.message.PlayerSearchReplyMessage("gui.netmusic.player.pick", java.util.List.of(), SONGS.subList(1, SONGS.size())));
            case "hud" -> { var f = net.minecraft.client.gui.Hud.class.getDeclaredField("isHidden"); f.setAccessible(true); f.setBoolean(mc.gui.hud, a[1].equals("off")); }
            case "clear" -> { mc.gui.hud.getChat().clearMessages(true); mc.gui.toastManager().clear(); }
            // 打开声音设置页（不用真的有唱片机）
            case "soundui" -> { try {
                Object tr = field(null, com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.class, "focus");
                var msg = (com.github.tartaricacid.netmusic.network.message.MusicStartMessage) field(tr, tr.getClass(), "message");
                var pc = com.github.tartaricacid.netmusic.client.gui.MusicPlayerScreen.class.getDeclaredConstructors()[0]; pc.setAccessible(true);
                Object parent = pc.newInstance(msg.pos(), java.util.List.of());
                if (a.length > 1) { mc.gui.setScreen((net.minecraft.client.gui.screens.Screen) parent); break; }
                var sc = Class.forName("com.github.tartaricacid.netmusic.client.gui.SoundSettingsScreen").getDeclaredConstructors()[0]; sc.setAccessible(true);
                mc.gui.setScreen((net.minecraft.client.gui.screens.Screen) sc.newInstance(parent));
            } catch (ReflectiveOperationException e) { log("soundui " + e); } }
            case "rclick" -> { String[] p = a[1].split(" "); screen.mouseClicked(new MouseButtonEvent(screen.width / 2.0 + Double.parseDouble(p[0]), screen.height / 2.0 + Double.parseDouble(p[1]), new MouseButtonInfo(3, 0)), false); }
            // 从界面的一点拖到另一点；最后写 keep 就不松手
            case "pull" -> { String[] p = a[1].split(" "); double cx = screen.width / 2.0, cy = screen.height / 2.0; var b = new MouseButtonInfo(LEFT, 0);
                double x1 = cx + Double.parseDouble(p[0]), y1 = cy + Double.parseDouble(p[1]), x2 = cx + Double.parseDouble(p[2]), y2 = cy + Double.parseDouble(p[3]);
                screen.mouseClicked(new MouseButtonEvent(x1, y1, b), false);
                for (int i = 1; i <= 5; i++) screen.mouseDragged(new MouseButtonEvent(x1 + (x2 - x1) * i / 5, y1 + (y2 - y1) * i / 5, b), (x2 - x1) / 5, (y2 - y1) / 5);
                if (p.length < 5) screen.mouseReleased(new MouseButtonEvent(x2, y2, b)); }
            case "curve" -> log("CURVE " + com.github.tartaricacid.netmusic.config.GeneralConfig.MUSIC_CURVE.get() + " bg=" + com.github.tartaricacid.netmusic.config.GeneralConfig.BACKGROUND_MUSIC.get() + " far=" + com.github.tartaricacid.netmusic.config.GeneralConfig.LYRIC_FAR.get() + " dir=" + com.github.tartaricacid.netmusic.config.GeneralConfig.MUSIC_DIRECTION.get()
                    + " lyrics=" + (com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.forLyrics() != null) + " near=" + (com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.nearby() != null));
            // 声音引擎里真正用的位置：方向、离耳朵多远、音源多大、多响
            case "al" -> { for (var e : mc.getSoundManager().soundEngine.instanceToChannel.entrySet()) if (e.getKey() instanceof com.github.tartaricacid.netmusic.client.audio.NetMusicSound) e.getValue().execute(c -> {
                float[] x = new float[1], y = new float[1], z = new float[1], lx = new float[1], ly = new float[1], lz = new float[1];
                org.lwjgl.openal.AL10.alGetSource3f(c.source, org.lwjgl.openal.AL10.AL_POSITION, x, y, z); org.lwjgl.openal.AL10.alGetListener3f(org.lwjgl.openal.AL10.AL_POSITION, lx, ly, lz);
                log(String.format("AL %s off=%.2f,%.2f,%.2f radius=%.1f spat=%d gain=%.3f", a.length > 1 ? a[1] : "", x[0] - lx[0], y[0] - ly[0], z[0] - lz[0], org.lwjgl.openal.AL10.alGetSourcef(c.source, org.lwjgl.openal.EXTSourceRadius.AL_SOURCE_RADIUS),
                        org.lwjgl.openal.AL10.alGetSourcei(c.source, org.lwjgl.openal.SOFTSourceSpatialize.AL_SOURCE_SPATIALIZE_SOFT), org.lwjgl.openal.AL10.alGetSourcef(c.source, org.lwjgl.openal.AL10.AL_GAIN))); }); }
            case "scale" -> { mc.options.guiScale().set(Integer.parseInt(a[1])); mc.resizeGui(); }
            // 找出放不下的按钮文字
            case "fit" -> { int all = 0; for (var c : screen.children()) if (c instanceof net.minecraft.client.gui.components.AbstractWidget w && !w.getMessage().getString().isEmpty()) { all++;
                int need = mc.font.width(w.getMessage()); if (need > w.getWidth() - 4) log("FIT 放不下 " + w.getMessage().getString() + " " + need + ">" + (w.getWidth() - 4)); }
                log("FIT " + (a.length > 1 ? a[1] : "") + " " + screen.width + "x" + screen.height + " 查了 " + all); }
            case "lyricui" -> { try { var tr = field(null, com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.class, "focus");
                var msg = (com.github.tartaricacid.netmusic.network.message.MusicStartMessage) field(tr, tr.getClass(), "message");
                var pc = com.github.tartaricacid.netmusic.client.gui.MusicPlayerScreen.class.getDeclaredConstructors()[0]; pc.setAccessible(true);
                var sc = com.github.tartaricacid.netmusic.client.gui.LyricSettingsScreen.class.getDeclaredConstructors()[0]; sc.setAccessible(true);
                mc.gui.setScreen((net.minecraft.client.gui.screens.Screen) sc.newInstance(pc.newInstance(msg.pos(), java.util.List.of()))); } catch (ReflectiveOperationException e) { log("lyricui " + e); } }
            case "tips" -> { for (var c : screen.children()) if (c instanceof net.minecraft.client.gui.components.AbstractWidget w) { try { var h = (net.minecraft.client.gui.components.WidgetTooltipHolder) field(w, net.minecraft.client.gui.components.AbstractWidget.class, "tooltip"); if (h.get() != null) log("TIP " + w.getMessage().getString()); } catch (ReflectiveOperationException e) { log("tips " + e); } } }
            // hold f s j g 里写了哪个就按住哪个，"hold -" 全放开
            case "hold" -> { forward = a[1].contains("f"); sprint = a[1].contains("s"); jump = a[1].contains("j"); glide = a[1].contains("g");
                mc.options.keyUp.setDown(false); mc.options.keySprint.setDown(false); mc.options.keyJump.setDown(false); }
            case "rockets" -> rocketEvery = Integer.parseInt(a[1]);
            case "yawrate" -> yawRate = Float.parseFloat(a[1]);
            case "csv" -> { if (csv != null) csv.close(); csv = null; csvStart = System.nanoTime();
                if (!a[1].equals("off")) try { csv = new java.io.PrintWriter(a[1]); } catch (java.io.IOException e) { log("csv " + e); } }
            case "quit" -> mc.stop();
            case "shot" -> Screenshot.grab(mc.gameDirectory, a[1] + ".png", mc.gameRenderer.mainRenderTarget(), 1, c -> {});
        }
        log("did " + line);
    }

    static com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo song(String name, int seconds) {
        return new com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo("https://music.163.com/song/media/outer/url?id=1.mp3", name, seconds, "", false, false, java.util.List.of("示例歌手"));
    }

    static final java.util.List<com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo> SONGS = java.util.List.of(
            song("方块上的晚风", 216), song("矿洞里的回声", 187), song("日出之前回到家", 243), song("雪地里的篝火", 201), song("一路向北的船", 265), song("麦田慢慢黄了", 178), song("末影人的舞步", 194), song("下界没有雨天", 232));

    static void demo(net.minecraft.core.BlockPos pos, int from) throws ReflectiveOperationException {
        var type = com.github.tartaricacid.netmusic.client.lyric.CoverArt.class;
        String url = "https://y.gtimg.cn/demo.jpg";
        try {
            @SuppressWarnings("unchecked") var covers = (java.util.Map<String, Object>) field(null, type, "COVERS");
            if (covers.get(url) == null) {
                int size = (Integer) field(null, type, "SIZE");
                var image = new java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_RGB);
                var g = image.createGraphics();
                g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(javax.imageio.ImageIO.read(new java.io.File("cover.png")), 0, 0, size, size, null);
                g.dispose();
                var pixels = new com.mojang.blaze3d.platform.NativeImage(size, size, false);
                for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) pixels.setPixel(x, y, 0xFF000000 | image.getRGB(x, y));
                var vivid = type.getDeclaredMethod("vivid", java.awt.image.BufferedImage.class); vivid.setAccessible(true);
                var make = type.getDeclaredConstructors()[0]; make.setAccessible(true);
                covers.put(url, make.newInstance(net.minecraft.client.renderer.texture.TextureResources.from2dImage(() -> "demo cover", pixels), vivid.invoke(null, image)));
            }
            com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer.start(new com.github.tartaricacid.netmusic.network.message.MusicStartMessage(pos, (int) (System.nanoTime() >> 20) & 0xFFFFFF,
                    "http://127.0.0.1:8399/silence.mp3", "方块上的晚风 - 示例歌手", 216000, from, Files.readString(Path.of("demo.json")), url, new com.github.tartaricacid.netmusic.network.message.MusicStartMessage.Range(64, 512)));
            com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics.refresh();
        } catch (java.io.IOException e) { log("demo failed " + e); }
    }

    static void playlist(net.minecraft.core.BlockPos pos) {
        var entries = new java.util.ArrayList<com.github.tartaricacid.netmusic.tileentity.Playlist.Entry>();
        for (var one : SONGS) entries.add(new com.github.tartaricacid.netmusic.tileentity.Playlist.Entry(entries.size() + 1, one));
        com.github.tartaricacid.netmusic.client.gui.MusicPlayerScreen.onList(new com.github.tartaricacid.netmusic.network.message.PlaylistMessage(pos, true, entries));
        com.github.tartaricacid.netmusic.client.gui.MusicPlayerScreen.onState(new com.github.tartaricacid.netmusic.network.message.PlayerStateMessage(pos, 1, "loop", true, false, 216000, 74000));
        com.github.tartaricacid.netmusic.client.gui.MusicPlayerScreen.onOptions(new com.github.tartaricacid.netmusic.network.message.PlayerOptionsMessage(pos, false));
    }

    static net.minecraft.core.BlockPos pos(String s) {
        String[] p = s.split(" ");
        return new net.minecraft.core.BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
    }
}
