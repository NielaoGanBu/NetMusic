package com.github.tartaricacid.netmusic.client.gui;

import com.github.tartaricacid.netmusic.client.lyric.FloatingLyrics;
import com.github.tartaricacid.netmusic.client.lyric.LyricEffect;
import com.github.tartaricacid.netmusic.client.lyric.LyricPreview;
import com.github.tartaricacid.netmusic.client.lyric.LyricStyle;
import com.github.tartaricacid.netmusic.config.ConfigValue;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * 歌词设置，只影响自己。面板靠左，画面不变暗，右边直接看效果。
 * 调位置时换成底下一条，歌词显示在真正的位置上，可以直接拖
 */
public class LyricSettingsScreen extends Screen {
    private static final int LEFT = 6;
    private static final int WIDTH = 150;
    private static final int PAD = 6;
    private static final int ROW = 19;
    private static final int BUTTON = 17;
    private static final int HEIGHT = 22 + ROW * 10 + 20;
    private static final int SWATCH = 13;
    /**
     * 面板右边缘
     */
    public static final int RIGHT = LEFT + WIDTH;
    private static final String COVER = "cover";
    private static final String[] COLORS = {COVER, "#FFFFFF", "#FFD166", "#FF8A4C", "#FF5C8A", "#C77DFF", "#5CA8FF", "#4CE0D2", "#7BE05C"};

    private static final int PLACE_HEIGHT = ROW * 3 + PAD * 2 - 2;
    private static final List<ConfigValue<?>> LOOK = List.of(GeneralConfig.LYRIC_STYLE, GeneralConfig.LYRIC_EFFECT, GeneralConfig.LYRIC_SPEED,
            GeneralConfig.LYRIC_TRANSLATION, GeneralConfig.LYRIC_FAR, GeneralConfig.SONG_CARD, GeneralConfig.LYRIC_GLOW, GeneralConfig.LYRIC_WIGGLE,
            GeneralConfig.LYRIC_COLOR, GeneralConfig.LYRIC_GROUND, GeneralConfig.LYRIC_THICK);
    private static final List<ConfigValue<?>> PLACE = List.of(GeneralConfig.LYRIC_X, GeneralConfig.LYRIC_Y, GeneralConfig.LYRIC_SIZE,
            GeneralConfig.LYRIC_DISTANCE, GeneralConfig.LYRIC_SCATTER, GeneralConfig.LYRIC_PIN, GeneralConfig.LYRIC_HEIGHT);

    private final MusicPlayerScreen parent;
    private final List<AbstractWidget> floatOnly = new ArrayList<>();
    private boolean returning;
    private int top;
    /**
     * 正在调位置和大小
     */
    private boolean placing;
    private boolean dragging;
    private float dragX;
    private float dragY;

    LyricSettingsScreen(MusicPlayerScreen parent) {
        super(Component.translatable("gui.netmusic.lyric.title"));
        this.parent = parent;
    }

    public boolean placing() {
        return placing;
    }

    private void place(boolean now) {
        placing = now;
        dragging = false;
        FloatingLyrics.refresh();
        rebuildWidgets();
    }

    MusicPlayerScreen parent() {
        return parent;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("gui.netmusic.lyric." + key, args);
    }

    /**
     * 光看名字猜不出作用的，鼠标停上去有说明。语言文件里没写就没有
     */
    static @Nullable Tooltip tip(String key) {
        return Language.getInstance().has(key + ".tip") ? Tooltip.create(Component.translatable(key + ".tip")) : null;
    }

    @Override
    protected void init() {
        floatOnly.clear();
        if (placing) {
            initPlacing();
            return;
        }
        top = Math.max(2, (height - HEIGHT) / 2);
        int x = LEFT + PAD;
        int room = WIDTH - PAD * 2;
        int half = (room - 4) / 2;
        int y = top + 20;
        addRenderableWidget(Button.builder(Component.translatable("gui.netmusic.player.lyric." + LyricStyle.current().id), b -> {
            LyricStyle.cycle();
            rebuildWidgets();
        }).pos(x, y).size(room, BUTTON).build());
        y += ROW;
        effect(Component.literal("<"), x, y, BUTTON, -1);
        effect(text("effect", text("effect." + LyricEffect.current().id)), x + BUTTON + 1, y, room - BUTTON * 2 - 2, 1);
        effect(Component.literal(">"), x + room - BUTTON, y, BUTTON, 1);
        y += ROW;
        floatOnly.add(toggle("ground", GeneralConfig.LYRIC_GROUND, x, y, room, this::rebuildWidgets));
        y += ROW;
        slider("speed", GeneralConfig.LYRIC_SPEED, 30, 200, 10, x, y, room);
        y += ROW;
        floatOnly.add(addRenderableWidget(Button.builder(text("place"), b -> place(true)).pos(x, y).size(half, BUTTON).build()));
        // 机器上方的歌词本来就只有走近才看得到
        toggle("far", GeneralConfig.LYRIC_FAR, x + half + 4, y, half).active =
                LyricStyle.current() == LyricStyle.FLOAT || LyricStyle.current() == LyricStyle.SIDE;
        y += ROW;
        toggle("translation", GeneralConfig.LYRIC_TRANSLATION, x, y, half).active = LyricStyle.current() != LyricStyle.OFF;
        toggle("card", GeneralConfig.SONG_CARD, x + half + 4, y, half);
        y += ROW;
        slider("glow", GeneralConfig.LYRIC_GLOW, 0, 200, 10, x, y, room);
        y += ROW;
        // 定在原地的字不抖，换成调厚度
        if (GeneralConfig.LYRIC_GROUND.get()) {
            slider("thick", GeneralConfig.LYRIC_THICK, 20, 300, 10, x, y, room);
        } else {
            slider("wiggle", GeneralConfig.LYRIC_WIGGLE, 0, 200, 10, x, y, room);
        }
        // 中间隔两行放颜色
        y = top + HEIGHT - PAD - BUTTON;
        addRenderableWidget(Button.builder(text("reset"), b -> reset()).pos(x, y).size(half, BUTTON).build());
        addRenderableWidget(Button.builder(text("done"), b -> onClose()).pos(x + half + 4, y).size(half, BUTTON).build());
        boolean floating = LyricStyle.current() == LyricStyle.FLOAT;
        floatOnly.forEach(widget -> widget.active = floating);
    }

    private void effect(Component label, int x, int y, int width, int step) {
        floatOnly.add(addRenderableWidget(Button.builder(label, b -> {
            LyricEffect.step(step);
            LyricPreview.restart();
            FloatingLyrics.refresh();
            rebuildWidgets();
        }).pos(x, y).size(width, BUTTON).build()));
    }

    // ---- 位置和大小 ----

    private int barWidth() {
        return Math.min(width - 8, 414);
    }

    private int barTop() {
        return height - PLACE_HEIGHT - 3;
    }

    private void initPlacing() {
        int each = (barWidth() - PAD * 2 - 8) / 3;
        int first = (width - barWidth()) / 2 + PAD;
        int second = first + each + 4;
        int third = second + each + 4;
        int y = barTop() + PAD;
        slider(value -> value == 0 ? text("x.middle") : text(value > 0 ? "x.right" : "x.left", Math.abs(value)), GeneralConfig.LYRIC_X, -40, 40, 1, first, y, each);
        boolean ground = GeneralConfig.LYRIC_GROUND.get();
        if (ground) {
            slider(value -> value == 0 ? text("height.none") : text("height", value / 10f), GeneralConfig.LYRIC_HEIGHT, 0, 50, 1, second, y, each);
        } else {
            slider(value -> value == 0 ? text("y.middle") : text(value > 0 ? "y.up" : "y.down", Math.abs(value)), GeneralConfig.LYRIC_Y, -25, 20, 1, second, y, each);
        }
        slider("size", GeneralConfig.LYRIC_SIZE, 30, 300, 5, third, y, each);
        y += ROW;
        slider("distance", GeneralConfig.LYRIC_DISTANCE, 5, 20, 1, first, y, each);
        slider(value -> value == 0 ? text("scatter.none") : text("scatter", value), GeneralConfig.LYRIC_SCATTER, 0, 100, 10, second, y, each);
        // 定在原地时每句都在一个地方，也不会跟着视角
        floatOnly.getLast().active = !ground;
        floatOnly.getLast().setTooltip(tip("gui.netmusic.lyric.scatter"));
        toggle("pin", GeneralConfig.LYRIC_PIN, third, y, each).active = !ground;
        y += ROW;
        addRenderableWidget(Button.builder(text("reset"), b -> {
            reset(PLACE);
            rebuildWidgets();
        }).pos(second, y).size(each, BUTTON).build());
        addRenderableWidget(Button.builder(text("back"), b -> place(false)).pos(third, y).size(each, BUTTON).build());
    }

    private void nudge(ConfigValue<Integer> setting, int next) {
        int before = setting.get();
        setting.set(next);
        if (setting.get() != before) {
            FloatingLyrics.refresh();
        }
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!dragging) {
            return super.mouseDragged(event, dx, dy);
        }
        // 屏幕高度正好是视野的度数
        float degrees = minecraft.options.fov().get() / (float) height;
        dragX = Math.clamp(dragX + (float) dx * degrees, -40, 40);
        if (GeneralConfig.LYRIC_GROUND.get()) {
            // 拖多少度，在那么远的地方就是多少格
            float each = (float) Math.toRadians(degrees) * FloatingLyrics.anchorDistance() * 10;
            dragY = Math.clamp(dragY - (float) dy * each, 0, 50);
            nudge(GeneralConfig.LYRIC_X, Math.round(dragX));
            nudge(GeneralConfig.LYRIC_HEIGHT, Math.round(dragY));
            return true;
        }
        dragY = Math.clamp(dragY - (float) dy * degrees, -25, 20);
        nudge(GeneralConfig.LYRIC_X, Math.round(dragX));
        nudge(GeneralConfig.LYRIC_Y, Math.round(dragY));
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging) {
            dragging = false;
            rebuildWidgets();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sideways, double amount) {
        if (placing && amount != 0) {
            nudge(GeneralConfig.LYRIC_SIZE, GeneralConfig.LYRIC_SIZE.get() + (amount > 0 ? 5 : -5));
            rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(x, y, sideways, amount);
    }

    private AbstractWidget toggle(String key, ConfigValue<Boolean> value, int x, int y, int width) {
        return toggle(key, value, x, y, width, () -> {
        });
    }

    private AbstractWidget toggle(String key, ConfigValue<Boolean> value, int x, int y, int width, Runnable after) {
        return addRenderableWidget(Button.builder(text(key + (value.get() ? ".on" : ".off")), b -> {
            value.set(!value.get());
            b.setMessage(text(key + (value.get() ? ".on" : ".off")));
            FloatingLyrics.refresh();
            after.run();
        }).tooltip(tip("gui.netmusic.lyric." + key)).pos(x, y).size(width, BUTTON).build());
    }

    private void slider(String key, ConfigValue<Integer> setting, int min, int max, int step, int x, int y, int width) {
        slider(value -> text(key, value), setting, min, max, step, x, y, width);
    }

    private void slider(IntFunction<Component> label, ConfigValue<Integer> setting, int min, int max, int step, int x, int y, int width) {
        floatOnly.add(addRenderableWidget(new AbstractSliderButton(x, y, width, BUTTON,
                label.apply(setting.get()), (setting.get() - min) / (double) (max - min)) {
            @Override
            protected void updateMessage() {
                setMessage(label.apply(setting.get()));
            }

            @Override
            protected void applyValue() {
                int next = min + (int) Math.round(this.value * (max - min) / step) * step;
                if (next != setting.get()) {
                    setting.set(next);
                    FloatingLyrics.refresh();
                }
            }
        }));
    }

    private void reset() {
        reset(LOOK);
        reset(PLACE);
        LyricPreview.restart();
        rebuildWidgets();
    }

    private static void reset(List<ConfigValue<?>> values) {
        values.forEach(value -> value.set(null));
        FloatingLyrics.refresh();
    }

    // ---- 颜色 ----

    private int colorY() {
        return top + 20 + ROW * 8 + 13;
    }

    private int colorX(int index) {
        return LEFT + PAD + index * 15 + (index > 0 ? 4 : 0);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        // 不调用父类：背景不变暗也不模糊，歌词才看得清
        if (placing) {
            int left = (width - barWidth()) / 2;
            graphics.fill(left - 1, barTop() - 1, left + barWidth() + 1, height - 2, 0xFF000000);
            graphics.fill(left, barTop(), left + barWidth(), height - 3, 0xF0202225);
            // 占着第三行的第一格，窄屏幕上字多了就缩小
            int room = (barWidth() - PAD * 2 - 8) / 3;
            Component hint = text("place.hint");
            float scale = Math.min(room / (float) font.width(hint), 1);
            graphics.pose().pushMatrix();
            graphics.pose().translate(left + PAD, barTop() + PAD + ROW * 2 + (BUTTON - 8 * scale) / 2);
            graphics.pose().scale(scale, scale);
            graphics.text(font, hint, 0, 0, 0xFFB4B8C2, false);
            graphics.pose().popMatrix();
            return;
        }
        graphics.fill(LEFT - 1, top - 1, RIGHT + 1, top + HEIGHT + 1, 0xFF000000);
        graphics.fill(LEFT, top, RIGHT, top + HEIGHT, 0xF0202225);
        graphics.text(font, title, LEFT + PAD, top + 7, 0xFFF0F0F0, false);

        boolean floating = LyricStyle.current() == LyricStyle.FLOAT;
        String now = GeneralConfig.LYRIC_COLOR.get();
        boolean cover = LyricStyle.chosenColor() < 0;
        graphics.text(font, text(cover ? "color.cover" : "color"), LEFT + PAD, colorY() - 11, floating ? 0xFFF0F0F0 : 0xFF6A6F76, false);
        for (int i = 0; i < COLORS.length; i++) {
            int x = colorX(i);
            int y = colorY();
            boolean chosen = i == 0 ? cover : COLORS[i].equalsIgnoreCase(now);
            graphics.fill(x - 1, y - 1, x + SWATCH + 1, y + SWATCH + 1, chosen && floating ? 0xFFFFFFFF : 0xFF000000);
            int alpha = floating ? 0xFF000000 : 0x50000000;
            if (i == 0) {
                // 跟着封面走：几条颜色拼在一起
                for (int part = 0; part < SWATCH; part++) {
                    graphics.fill(x + part, y, x + part + 1, y + SWATCH, alpha | net.minecraft.util.Mth.hsvToRgb(part / (float) SWATCH, 0.6f, 1) & 0xFFFFFF);
                }
            } else {
                graphics.fill(x, y, x + SWATCH, y + SWATCH, alpha | Integer.parseInt(COLORS[i].substring(1), 16));
            }
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (placing) {
            if (event.isLeftMouse() && event.y() < barTop()) {
                dragging = true;
                dragX = GeneralConfig.LYRIC_X.get();
                dragY = (GeneralConfig.LYRIC_GROUND.get() ? GeneralConfig.LYRIC_HEIGHT : GeneralConfig.LYRIC_Y).get();
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }
        if (event.isLeftMouse() && LyricStyle.current() == LyricStyle.FLOAT && event.y() >= colorY() && event.y() < colorY() + SWATCH) {
            for (int i = 0; i < COLORS.length; i++) {
                if (event.x() >= colorX(i) && event.x() < colorX(i) + SWATCH) {
                    GeneralConfig.LYRIC_COLOR.set(COLORS[i]);
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public void onClose() {
        if (placing) {
            place(false);
            return;
        }
        returning = true;
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void removed() {
        GeneralConfig.save();
        FloatingLyrics.refresh();
        if (!returning) {
            parent.closed();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
