package com.github.tartaricacid.netmusic.client.gui;

import com.github.tartaricacid.netmusic.client.audio.NetMusicSound;
import com.github.tartaricacid.netmusic.client.audio.SoundCurve;
import com.github.tartaricacid.netmusic.client.audio.SoundCurve.Point;
import com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer;
import com.github.tartaricacid.netmusic.client.lyric.LyricStyle;
import com.github.tartaricacid.netmusic.config.ConfigValue;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import com.github.tartaricacid.netmusic.network.message.MusicStartMessage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

/**
 * 声音设置，只影响自己。上面是声音随距离变小的曲线，可以直接拖；歌还在放，改了马上听得到
 */
public class SoundSettingsScreen extends Screen {
    private static final int WIDTH = 300;
    private static final int PAD = 8;
    private static final int ROW = 20;
    private static final int BUTTON = 18;
    private static final int GRAPH_Y = 22;
    private static final int GRAPH_HEIGHT = 96;
    /**
     * 竖着的刻度写在图的左边
     */
    private static final int AXIS = 26;
    private static final int ROWS_Y = GRAPH_Y + GRAPH_HEIGHT + 15;
    private static final int HEIGHT = ROWS_Y + ROW * 4 + 4;
    private static final int REACH = 6;

    private static final int GREEN = 0xFF6FBF4A;
    private static final int BLUE = 0xFF5CA8FF;
    private static final int YELLOW = 0xFFFFD166;
    private static final int TEXT = 0xFFF0F0F0;
    private static final int DIM = 0xFF9A9FA6;

    private static final MusicStartMessage.Range USUAL = new MusicStartMessage.Range(64, 512);

    /**
     * 现成的几种形状：走到变背景音的几成远时，音量还剩几成
     */
    private enum Preset {
        EVEN("even"), SOFT("soft", 0.45f, 0.9f, 0.8f, 0.5f), QUICK("quick", 0.15f, 0.6f, 0.4f, 0.22f);

        final String id;
        final float[] middle;

        Preset(String id, float... middle) {
            this.id = id;
            this.middle = middle;
        }

        SoundCurve shape(int near, int background) {
            List<Point> points = new ArrayList<>(List.of(new Point(0, 100)));
            for (int i = 0; i < middle.length; i += 2) {
                points.add(new Point(Math.max(Math.round(near * middle[i]), i / 2 + 1), Math.round(Mth.lerp(middle[i + 1], background, 100))));
            }
            points.add(new Point(near, background));
            return new SoundCurve(points);
        }
    }

    private final MusicPlayerScreen parent;
    private boolean returning;
    private int left;
    private int top;
    /**
     * 图最右边是多少格。拖的时候不变，松手再重算
     */
    private int span = 96;
    /**
     * 正在拖第几个点，没在拖时为 -1
     */
    private int dragging = -1;
    /**
     * 开始拖的时候曲线什么样。拖最后一个点时，中间的点从这里按比例算，来回拖也不会走样
     */
    private SoundCurve before = SoundCurve.standard(64);
    /**
     * 拖着黄线试听的距离，没在试听时为负数
     */
    private float listening = -1;

    SoundSettingsScreen(MusicPlayerScreen parent) {
        super(Component.translatable("gui.netmusic.sound.title"));
        this.parent = parent;
    }

    MusicPlayerScreen parent() {
        return parent;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("gui.netmusic.sound." + key, args);
    }

    private MusicStartMessage.Range range() {
        SyncedMusicPlayer.Track track = SyncedMusicPlayer.at(parent.pos());
        return track == null ? USUAL : track.range();
    }

    private SoundCurve curve() {
        return SoundCurve.current(range());
    }

    // ---- 按钮 ----

    @Override
    protected void init() {
        left = (width - WIDTH) / 2;
        top = Math.max((height - HEIGHT) / 2, 1);
        SoundCurve curve = curve();
        before = curve;
        fitSpan();
        int half = (WIDTH - PAD * 2 - 4) / 2;
        int first = left + PAD;
        int second = first + half + 4;
        int y = top + ROWS_Y;
        slider(value -> text("near", value), () -> curve().near(), this::moveNear, SoundCurve.MIN_NEAR, SoundCurve.MAX_NEAR, first, y, half)
                .setTooltip(LyricSettingsScreen.tip("gui.netmusic.sound.near"));
        addRenderableWidget(Button.builder(text("preset", text("preset." + preset())), b -> nextPreset()).pos(second, y).size(half, BUTTON).build());
        y += ROW;
        toggle("background", GeneralConfig.BACKGROUND_MUSIC, first, y, half);
        slider(value -> text("background.volume", value), () -> curve().points().getLast().volume(), value -> {
            SoundCurve now = curve();
            now.withVolume(now.points().size() - 1, value).save();
        }, 0, 100, second, y, half).active = GeneralConfig.BACKGROUND_MUSIC.get();
        y += ROW;
        // 机器上方的歌词本来就只有走近才看得到
        AbstractWidget far = toggle("lyric", GeneralConfig.LYRIC_FAR, first, y, half);
        far.active = GeneralConfig.BACKGROUND_MUSIC.get() && (LyricStyle.current() == LyricStyle.FLOAT || LyricStyle.current() == LyricStyle.SIDE);
        slider(value -> value == 0 ? text("direction.none") : text("direction", value), GeneralConfig.MUSIC_DIRECTION::get, GeneralConfig.MUSIC_DIRECTION::set, 0, 100, second, y, half)
                .setTooltip(LyricSettingsScreen.tip("gui.netmusic.sound.direction"));
        y += ROW;
        addRenderableWidget(Button.builder(Component.translatable("gui.netmusic.lyric.reset"), b -> {
            List.of(GeneralConfig.MUSIC_CURVE, GeneralConfig.MUSIC_DIRECTION, GeneralConfig.BACKGROUND_MUSIC, GeneralConfig.LYRIC_FAR).forEach(value -> value.set(null));
            rebuildWidgets();
        }).pos(first, y).size(half, BUTTON).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.netmusic.lyric.back"), b -> onClose()).pos(second, y).size(half, BUTTON).build());
    }

    private void fitSpan() {
        span = Math.max(96, Mth.ceil(curve().near() * 1.4f / 32) * 32);
    }

    private void moveNear(int near) {
        int end = before.points().size() - 1;
        before.withNear(near).withVolume(end, curve().points().getLast().volume()).save();
        fitSpan();
    }

    private AbstractWidget toggle(String key, ConfigValue<Boolean> value, int x, int y, int width) {
        return addRenderableWidget(Button.builder(text(key + (value.get() ? ".on" : ".off")), b -> {
            value.set(!value.get());
            rebuildWidgets();
        }).tooltip(LyricSettingsScreen.tip("gui.netmusic.sound." + key)).pos(x, y).size(width, BUTTON).build());
    }

    private AbstractWidget slider(IntFunction<Component> label, IntSupplier get, IntConsumer set, int min, int max, int x, int y, int width) {
        return addRenderableWidget(new AbstractSliderButton(x, y, width, BUTTON, label.apply(get.getAsInt()), (get.getAsInt() - min) / (double) (max - min)) {
            @Override
            protected void updateMessage() {
                setMessage(label.apply(get.getAsInt()));
            }

            @Override
            protected void applyValue() {
                int next = min + (int) Math.round(value * (max - min));
                if (next != get.getAsInt()) {
                    set.accept(next);
                }
            }
        });
    }

    private String preset() {
        SoundCurve now = curve();
        for (Preset each : Preset.values()) {
            if (each.shape(now.near(), now.points().getLast().volume()).equals(now)) {
                return each.id;
            }
        }
        return "own";
    }

    private void nextPreset() {
        SoundCurve now = curve();
        String id = preset();
        int next = 0;
        for (Preset each : Preset.values()) {
            if (each.id.equals(id)) {
                next = (each.ordinal() + 1) % Preset.values().length;
            }
        }
        Preset.values()[next].shape(now.near(), now.points().getLast().volume()).save();
        rebuildWidgets();
    }

    // ---- 图 ----

    private int graphLeft() {
        return left + PAD + AXIS;
    }

    private int graphRight() {
        return left + WIDTH - PAD;
    }

    private int graphTop() {
        return top + GRAPH_Y;
    }

    private int graphBottom() {
        return graphTop() + GRAPH_HEIGHT;
    }

    private int xOf(float distance) {
        return graphLeft() + Math.round(Math.min(distance / span, 1) * (graphRight() - graphLeft() - 1));
    }

    private int yOf(float volume) {
        return graphBottom() - 1 - Math.round(volume * (GRAPH_HEIGHT - 5));
    }

    private float distanceAt(double x) {
        return Math.clamp((float) (x - graphLeft()) / (graphRight() - graphLeft() - 1), 0, 1) * span;
    }

    private int volumeAt(double y) {
        return Math.clamp(Math.round((float) (graphBottom() - 1 - y) / (GRAPH_HEIGHT - 5) * 100), 0, 100);
    }

    /**
     * @return 真正站的地方离唱片机多远；正在试听时是试听的距离
     */
    private float here() {
        return listening >= 0 ? listening : (float) minecraft.gameRenderer.mainCamera().position().distanceTo(Vec3.atCenterOf(parent.pos()));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        // 不调用父类：背景不变暗也不模糊，看得见自己站在哪
        graphics.fill(left - 1, top - 1, left + WIDTH + 1, top + HEIGHT + 1, 0xFF000000);
        graphics.fill(left, top, left + WIDTH, top + HEIGHT, 0xF0202225);
        graphics.text(font, title, left + PAD, top + 7, TEXT, false);
        Component hint = text("hint");
        graphics.text(font, hint, left + WIDTH - PAD - font.width(hint), top + 7, DIM, false);
        extractGraph(graphics);
    }

    private void extractGraph(GuiGraphicsExtractor graphics) {
        MusicStartMessage.Range range = range();
        SoundCurve curve = curve();
        int bottom = graphBottom();
        int border = xOf(curve.near());
        graphics.fill(graphLeft(), graphTop(), graphRight(), bottom, 0xFF17181B);
        graphics.fill(border, graphTop(), graphRight(), bottom, 0xFF1B2430);
        for (int volume = 0; volume <= 100; volume += 50) {
            String label = volume + "%";
            graphics.fill(graphLeft(), yOf(volume / 100f), graphRight(), yOf(volume / 100f) + 1, 0xFF2C2F34);
            graphics.text(font, label, graphLeft() - 3 - font.width(label), Math.min(yOf(volume / 100f) - 3, bottom - 8), DIM, false);
        }
        int step = span <= 128 ? 16 : span <= 224 ? 32 : 64;
        for (int distance = 0; distance <= span; distance += step) {
            String label = String.valueOf(distance);
            int x = xOf(distance);
            graphics.fill(x, graphTop(), x + 1, bottom, 0xFF2C2F34);
            graphics.text(font, label, Math.min(x - font.width(label) / 2, graphRight() - font.width(label)), bottom + 3, DIM, false);
        }
        int last = yOf(NetMusicSound.volumeAt(0, range));
        for (int x = graphLeft(); x < graphRight(); x++) {
            int y = yOf(NetMusicSound.volumeAt(distanceAt(x), range));
            int color = x < border ? GREEN : BLUE;
            graphics.fill(x, y, x + 1, bottom, color & 0xFFFFFF | 0x38000000);
            graphics.fill(x, Math.min(y, last), x + 1, Math.max(y, last) + 1, color);
            last = y;
        }
        Component far = text(GeneralConfig.BACKGROUND_MUSIC.get() ? "zone" : "zone.off");
        if (graphRight() - border > font.width(far) + 10) {
            // 写在线的上面，线太高就写到下面；右上角留给状态
            int line = yOf(NetMusicSound.volumeAt(span, range));
            graphics.text(font, far, border + 7, line - 12 > graphTop() + 13 ? line - 12 : line + 6, BLUE, false);
        }

        float here = here();
        int at = xOf(here);
        graphics.fill(at, graphTop(), at + 1, bottom, YELLOW);
        for (int i = 0; i < 4; i++) {
            graphics.fill(at - 3 + i, graphTop() + i, at + 4 - i, graphTop() + i + 1, YELLOW);
        }
        Component status = text(listening >= 0 ? "listening" : "here", Math.round(here), Math.round(NetMusicSound.volumeAt(here, range) * 100));
        // 写在右上角。右半边的线顶到那里时，改写到右下角
        boolean crowded = false;
        for (int x = graphRight() - font.width(status) - 8; x < graphRight(); x += 2) {
            crowded |= yOf(NetMusicSound.volumeAt(distanceAt(x), range)) < graphTop() + 16;
        }
        graphics.text(font, status, graphRight() - font.width(status) - 4, crowded ? bottom - 11 : graphTop() + 3, YELLOW, true);

        int hovered = dragging >= 0 ? dragging : pointAt(minecraft.mouseHandler.getScaledXPos(minecraft.getWindow()), minecraft.mouseHandler.getScaledYPos(minecraft.getWindow()));
        for (int i = 0; i < curve.points().size(); i++) {
            Point point = curve.points().get(i);
            boolean end = i == curve.points().size() - 1;
            int x = xOf(point.distance());
            int y = yOf(end && !GeneralConfig.BACKGROUND_MUSIC.get() ? 0 : point.volume() / 100f);
            int size = i == hovered ? 4 : 3;
            graphics.fill(x - size, y - size, x + size + 1, y + size + 1, 0xFF000000);
            graphics.fill(x - size + 1, y - size + 1, x + size, y + size, i == hovered ? 0xFFFFFFFF : end ? BLUE : GREEN);
        }
        if (dragging >= 0) {
            Point point = curve.points().get(dragging);
            Component label = text("point", point.distance(), point.volume());
            int x = Math.clamp(xOf(point.distance()) - font.width(label) / 2, graphLeft() + 2, graphRight() - font.width(label) - 2);
            int y = yOf(point.volume() / 100f);
            graphics.text(font, label, x, y - 14 > graphTop() + 12 ? y - 14 : y + 8, 0xFFFFFFFF, true);
        }
    }

    // ---- 鼠标 ----

    private boolean overGraph(double x, double y) {
        return x >= graphLeft() - REACH && x < graphRight() + REACH && y >= graphTop() - 2 && y < graphBottom() + REACH;
    }

    private int pointAt(double x, double y) {
        List<Point> points = curve().points();
        int best = -1;
        double nearest = REACH + 1;
        for (int i = 0; i < points.size(); i++) {
            boolean silent = i == points.size() - 1 && !GeneralConfig.BACKGROUND_MUSIC.get();
            double away = Math.max(Math.abs(x - xOf(points.get(i).distance())), Math.abs(y - yOf(silent ? 0 : points.get(i).volume() / 100f)));
            if (away < nearest) {
                nearest = away;
                best = i;
            }
        }
        return best;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!overGraph(event.x(), event.y()) || !event.isLeftMouse() && !event.isRightMouse()) {
            return super.mouseClicked(event, doubleClick);
        }
        SoundCurve curve = curve();
        int point = pointAt(event.x(), event.y());
        if (event.isRightMouse()) {
            // 两头的点不能删
            if (point > 0 && point < curve.points().size() - 1) {
                List<Point> points = new ArrayList<>(curve.points());
                points.remove(point);
                new SoundCurve(points).save();
                rebuildWidgets();
            }
            return true;
        }
        if (point < 0 && Math.abs(event.x() - xOf(here())) <= 4) {
            listen(event.x());
            return true;
        }
        if (point < 0 && Math.abs(event.y() - yOf(NetMusicSound.volumeAt(distanceAt(event.x()), range()))) <= REACH + 2) {
            point = add(curve, Math.round(distanceAt(event.x())), volumeAt(event.y()));
        }
        dragging = point;
        before = curve();
        return true;
    }

    /**
     * @return 新加的是第几个点；加不进去时为 -1
     */
    private static int add(SoundCurve curve, int distance, int volume) {
        List<Point> points = new ArrayList<>(curve.points());
        if (points.size() >= SoundCurve.MAX_POINTS) {
            return -1;
        }
        for (int i = 1; i < points.size(); i++) {
            if (distance > points.get(i - 1).distance() && distance < points.get(i).distance()) {
                points.add(i, new Point(distance, volume));
                new SoundCurve(points).save();
                return i;
            }
        }
        return -1;
    }

    private void listen(double x) {
        listening = distanceAt(x);
        NetMusicSound.preview(listening);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (listening >= 0) {
            listen(event.x());
            return true;
        }
        if (dragging < 0) {
            return super.mouseDragged(event, dx, dy);
        }
        int distance = Math.round(distanceAt(event.x()));
        int end = before.points().size() - 1;
        // 关了背景音时最后一个点贴着底，只能左右拖
        int volume = dragging == end && !GeneralConfig.BACKGROUND_MUSIC.get() ? before.points().get(end).volume() : volumeAt(event.y());
        SoundCurve changed = before;
        if (dragging == end) {
            changed = before.withNear(distance);
        } else if (dragging > 0) {
            List<Point> points = new ArrayList<>(before.points());
            points.set(dragging, new Point(Math.clamp(distance, points.get(dragging - 1).distance() + 1, points.get(dragging + 1).distance() - 1), volume));
            changed = new SoundCurve(points);
        }
        changed.withVolume(dragging, volume).save();
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (listening >= 0) {
            stopListening();
            return true;
        }
        if (dragging >= 0) {
            dragging = -1;
            rebuildWidgets();
            return true;
        }
        boolean handled = super.mouseReleased(event);
        // 拖完滑条，图的宽度和预设的名字也要跟上
        rebuildWidgets();
        return handled;
    }

    private void stopListening() {
        listening = -1;
        NetMusicSound.preview(-1);
    }

    @Override
    public void onClose() {
        returning = true;
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void removed() {
        stopListening();
        GeneralConfig.save();
        if (!returning) {
            parent.closed();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
