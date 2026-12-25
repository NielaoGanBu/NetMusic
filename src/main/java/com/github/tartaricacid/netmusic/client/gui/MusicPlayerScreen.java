package com.github.tartaricacid.netmusic.client.gui;

import com.github.tartaricacid.netmusic.client.audio.NetMusicSound;
import com.github.tartaricacid.netmusic.client.audio.SyncedMusicPlayer;
import com.github.tartaricacid.netmusic.client.network.ClientNetWorkHandler;
import com.github.tartaricacid.netmusic.config.GeneralConfig;
import com.github.tartaricacid.netmusic.item.ItemMusicCD.SongInfo;
import com.github.tartaricacid.netmusic.network.message.BurnerQueryMessage;
import com.github.tartaricacid.netmusic.network.message.PlayerActionMessage;
import com.github.tartaricacid.netmusic.network.message.PlayerActionMessage.Action;
import com.github.tartaricacid.netmusic.network.message.PlayerSearchMessage;
import com.github.tartaricacid.netmusic.network.message.PlayerSearchReplyMessage;
import com.github.tartaricacid.netmusic.network.message.PlayerOptionsMessage;
import com.github.tartaricacid.netmusic.network.message.PlayerStateMessage;
import com.github.tartaricacid.netmusic.network.message.PlaylistMessage;
import com.github.tartaricacid.netmusic.server.Provider;
import com.github.tartaricacid.netmusic.tileentity.Playlist;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 唱片机的界面：上面是进度条和按钮，下面是歌单，点“加歌”换成搜索。
 * 歌单和进度都以服务器发来的为准，这里只负责显示和转达点击。
 */
public class MusicPlayerScreen extends Screen {
    private static final int WIDTH = 300;
    private static final int HEIGHT = 214;
    private static final int PAD = 8;
    private static final int BAR_Y = 28;
    private static final int LIST_Y = 66;
    private static final int LIST_BOTTOM = 186;
    private static final int SEARCH_HEIGHT = 40;
    private static final int ROW = 15;
    private static final int ICON = 12;

    private static final int PANEL = 0xF0202225;
    private static final int INSET = 0xFF17181B;
    private static final int HOVER = 0xFF2F3338;
    private static final int GREEN = 0xFF6FBF4A;
    private static final int TEXT = 0xFFF0F0F0;
    private static final int DIM = 0xFF9A9FA6;

    private static Provider provider = Provider.NETEASE;

    private final BlockPos pos;
    private List<Playlist.Entry> entries;
    private PlayerStateMessage state;
    private long stateNanos = System.nanoTime();
    private int left;
    private int top;

    private boolean searching;
    private boolean waiting;
    private EditBox input;
    private List<SongInfo> results = List.of();
    private Component tip = Component.empty();
    private int listScroll;
    private int resultScroll;
    /**
     * 正在拖的位置，0 到 1；没在拖时为负数
     */
    private double drag = -1;

    private Button playButton;
    private Button modeButton;
    private Button clearButton;
    private Button keepButton;
    /**
     * 服务器还是旧版、没有这个开关时为空
     */
    private @Nullable Boolean keepLoaded;
    /**
     * 点过一次“清空”，在这之前再点一次才真的清空
     */
    private boolean clearing;
    private long clearUntil = System.nanoTime();
    /**
     * 正转去歌词设置或声音设置，回来还接着用这个界面
     */
    private boolean settings;

    private MusicPlayerScreen(BlockPos pos, List<Playlist.Entry> entries) {
        super(Component.translatable("gui.netmusic.player.title"));
        this.pos = pos;
        this.entries = entries;
        this.state = new PlayerStateMessage(pos, 0, Playlist.Mode.SEQUENCE.id, false, false, 0, 0);
        this.searching = entries.isEmpty();
    }

    BlockPos pos() {
        return pos;
    }

    private static MusicPlayerScreen opened(BlockPos pos) {
        Screen now = Minecraft.getInstance().gui.screen();
        if (now instanceof LyricSettingsScreen lyric) {
            now = lyric.parent();
        } else if (now instanceof SoundSettingsScreen sound) {
            now = sound.parent();
        }
        return now instanceof MusicPlayerScreen screen && screen.pos.equals(pos) ? screen : null;
    }

    public static void onList(PlaylistMessage message) {
        MusicPlayerScreen screen = opened(message.pos());
        if (screen != null) {
            screen.entries = message.entries();
            screen.clampScroll();
            screen.refreshButtons();
        } else if (message.open()) {
            SyncedMusicPlayer.prefer(message.pos());
            Minecraft.getInstance().gui.setScreen(new MusicPlayerScreen(message.pos(), message.entries()));
        }
    }

    public static void onState(PlayerStateMessage message) {
        MusicPlayerScreen screen = opened(message.pos());
        if (screen != null) {
            screen.state = message;
            screen.stateNanos = System.nanoTime();
            screen.refreshButtons();
        }
    }

    public static void onOptions(PlayerOptionsMessage message) {
        MusicPlayerScreen screen = opened(message.pos());
        if (screen != null) {
            screen.keepLoaded = message.keepLoaded();
            screen.refreshButtons();
        }
    }

    public static void onSearch(PlayerSearchReplyMessage message) {
        if (Minecraft.getInstance().gui.screen() instanceof MusicPlayerScreen screen) {
            screen.waiting = false;
            if (!message.songs().isEmpty()) {
                screen.results = message.songs();
                screen.resultScroll = 0;
            }
            screen.tip = Component.translatable(message.tipKey().isEmpty() ? "gui.netmusic.player.pick" : message.tipKey(), message.numbers().toArray());
        }
    }

    private void send(Action action, int value) {
        ClientNetWorkHandler.sendToServer(new PlayerActionMessage(pos, action, value));
    }

    @Override
    protected void init() {
        settings = false;
        left = (width - WIDTH) / 2;
        top = (height - HEIGHT) / 2;
        int y = top + 42;
        button("previous", left + PAD, y, 42, () -> send(Action.PREVIOUS, 0));
        playButton = button("play", left + PAD + 46, y, 42, () -> send(Action.TOGGLE, 0));
        button("next", left + PAD + 92, y, 42, () -> send(Action.NEXT, 0));
        modeButton = button("mode.sequence", left + PAD + 138, y, 60, () -> send(Action.MODE, 0));
        volumeSlider(left + PAD + 202, y, WIDTH - PAD * 2 - 202);

        y = top + HEIGHT - 24;
        button(searching ? "back" : "add", left + PAD, y, 36, () -> {
            searching = !searching;
            tip = Component.empty();
            rebuildWidgets();
        });
        clearButton = button("clear", left + PAD + 40, y, 56, () -> {
            boolean sure = System.nanoTime() - clearUntil < 0;
            clearing = true;
            clearUntil = System.nanoTime() + (sure ? 0 : 3_000_000_000L);
            if (sure) {
                send(Action.CLEAR, 0);
            }
        });
        button("lyric", left + WIDTH - PAD - 52, y, 52, () -> {
            settings = true;
            minecraft.gui.setScreen(new LyricSettingsScreen(this));
        });
        button("sound", left + PAD + 100, y, 62, () -> {
            settings = true;
            minecraft.gui.setScreen(new SoundSettingsScreen(this));
        });

        keepButton = button("keep.off", left + PAD + 166, y, 62, () -> send(Action.KEEP_LOADED, Boolean.TRUE.equals(keepLoaded) ? 0 : 1));
        keepButton.setTooltip(Tooltip.create(label("keep.tip")));

        String text = input == null ? "" : input.getValue();
        input = new EditBox(font, left + PAD, top + LIST_Y + 20, WIDTH - PAD * 2 - 54, 18, Component.translatable("gui.netmusic.player.tips"));
        input.setHint(Component.translatable("gui.netmusic.player.tips"));
        input.setMaxLength(BurnerQueryMessage.MAX_TEXT);
        input.setValue(text);
        if (searching) {
            int x = left + PAD;
            for (Provider each : Provider.values()) {
                addRenderableWidget(Button.builder(Component.translatable(each.langKey()), b -> {
                    provider = each;
                    results = List.of();
                    tip = Component.empty();
                    setFocused(input);
                }).pos(x, top + LIST_Y).size(60, 18).build());
                x += 62;
            }
            addRenderableWidget(input);
            addRenderableWidget(Button.builder(Component.translatable("gui.netmusic.cd_burner.search"), b -> search())
                    .pos(left + WIDTH - PAD - 50, top + LIST_Y + 20).size(50, 18).build());
            setInitialFocus(input);
        }
        refreshButtons();
        clampScroll();
    }

    private Button button(String key, int x, int y, int width, Runnable action) {
        return addRenderableWidget(Button.builder(label(key), b -> {
            action.run();
            refreshButtons();
        }).pos(x, y).size(width, 18).build());
    }

    private void volumeSlider(int x, int y, int width) {
        addRenderableWidget(new AbstractSliderButton(x, y, width, 18, volumeText(), NetMusicSound.volumePercent() / 100.0) {
            @Override
            protected void updateMessage() {
                setMessage(volumeText());
            }

            @Override
            protected void applyValue() {
                GeneralConfig.MUSIC_VOLUME.set((int) Math.round(this.value * 100));
            }
        });
    }

    private static Component volumeText() {
        return Component.translatable("gui.netmusic.player.volume", NetMusicSound.volumePercent());
    }

    private static Component label(String key) {
        return Component.translatable("gui.netmusic.player." + key);
    }

    private void refreshButtons() {
        if (playButton != null) {
            playButton.setMessage(label(state.playing() || state.loading() ? "pause" : "play"));
            modeButton.setMessage(label("mode." + state.mode()));
            clearButton.active = !entries.isEmpty();
            clearButton.setMessage(label(System.nanoTime() - clearUntil < 0 ? "clear.sure" : "clear"));
            keepButton.active = keepLoaded != null;
            keepButton.setMessage(label(Boolean.TRUE.equals(keepLoaded) ? "keep.on" : "keep.off"));
        }
    }

    private void search() {
        if (waiting || input.getValue().isBlank()) {
            return;
        }
        waiting = true;
        results = List.of();
        tip = Component.translatable("gui.netmusic.cd_burner.waiting");
        ClientNetWorkHandler.sendToServer(new PlayerSearchMessage(pos, provider.id, input.getValue().trim()));
    }

    private long elapsedMs() {
        long passed = state.playing() && !state.loading() ? (System.nanoTime() - stateNanos) / 1_000_000L : 0;
        return Math.clamp(state.elapsedMs() + passed, 0, state.durationMs());
    }

    // ---- 画面 ----

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        super.extractBackground(graphics);
        graphics.fill(left - 1, top - 1, left + WIDTH + 1, top + HEIGHT + 1, 0xFF000000);
        graphics.fill(left, top, left + WIDTH, top + HEIGHT, PANEL);
        graphics.fill(left + PAD, listTop(), left + WIDTH - PAD, top + LIST_BOTTOM, INSET);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        super.extractRenderState(graphics);
        Minecraft minecraft = Minecraft.getInstance();
        double mouseX = minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
        double mouseY = minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
        extractProgress(graphics, mouseX, mouseY);
        if (searching) {
            extractProviders(graphics);
            extractResults(graphics, mouseX, mouseY);
        } else {
            extractList(graphics, mouseX, mouseY);
        }
    }

    private void extractProgress(GuiGraphicsExtractor graphics, double mouseX, double mouseY) {
        Playlist.Entry current = entries.stream().filter(entry -> entry.id() == state.current()).findFirst().orElse(null);
        String title = current == null ? label("idle").getString() : title(current.song());
        String side = state.loading() ? label("loading").getString() : label("count").getString().formatted(entries.size());
        int sideX = left + WIDTH - PAD - font.width(side);
        graphics.text(font, side, sideX, top + 10, DIM, false);
        graphics.text(font, fit(title, sideX - left - PAD - 8), left + PAD, top + 10, current == null ? DIM : TEXT, false);

        double part = drag >= 0 ? drag : state.durationMs() == 0 ? 0 : elapsedMs() / (double) state.durationMs();
        String now = time((long) (part * state.durationMs()));
        String total = time(state.durationMs());
        graphics.text(font, now, barLeft() - 6 - font.width(now), top + BAR_Y - 2, drag >= 0 ? TEXT : DIM, false);
        graphics.text(font, total, barRight() + 6, top + BAR_Y - 2, DIM, false);
        int y = top + BAR_Y;
        int x = barLeft() + (int) Math.round(part * (barRight() - barLeft()));
        graphics.fill(barLeft(), y, barRight(), y + 4, 0xFF44484E);
        graphics.fill(barLeft(), y, x, y + 4, GREEN);
        int grip = drag >= 0 || overBar(mouseX, mouseY) ? 5 : 3;
        graphics.fill(x - 2, y + 2 - grip, x + 2, y + 2 + grip, 0xFFFFFFFF);
    }

    private void extractProviders(GuiGraphicsExtractor graphics) {
        int x = left + PAD + provider.ordinal() * 62;
        graphics.fill(x + 1, top + LIST_Y + 16, x + 59, top + LIST_Y + 18, GREEN);
        graphics.text(font, fit(tip.getString(), WIDTH - PAD * 2 - 132), left + PAD + 130, top + LIST_Y + 5, DIM, false);
    }

    private void extractList(GuiGraphicsExtractor graphics, double mouseX, double mouseY) {
        if (entries.isEmpty()) {
            graphics.textWithWordWrap(font, label("empty"), left + PAD + 10, listTop() + 14, WIDTH - PAD * 2 - 20, DIM, false);
            return;
        }
        int hovered = rowAt(mouseX, mouseY);
        for (int i = 0; i < rows() && listScroll + i < entries.size(); i++) {
            int index = listScroll + i;
            Playlist.Entry entry = entries.get(index);
            boolean current = entry.id() == state.current();
            int y = listTop() + 1 + i * ROW;
            if (index == hovered) {
                graphics.fill(left + PAD, y, rowRight(), y + ROW, HOVER);
            }
            if (current) {
                graphics.fill(left + PAD, y, left + PAD + 2, y + ROW, GREEN);
            }
            String number = String.valueOf(index + 1);
            graphics.text(font, number, left + PAD + 22 - font.width(number), y + 4, current ? GREEN : DIM, false);
            int right = rowRight() - 4;
            if (index == hovered) {
                icon(graphics, "×", 0, y, mouseX, index, true);
                icon(graphics, "↓", 1, y, mouseX, index, index + 1 < entries.size());
                icon(graphics, "↑", 2, y, mouseX, index, index > 0);
                right = rowRight() - ICON * 3 - 4;
            } else {
                String length = time(entry.song().songTime * 1000L);
                right -= font.width(length);
                graphics.text(font, length, right, y + 4, DIM, false);
                right -= 6;
            }
            graphics.text(font, fit(title(entry.song()), right - left - PAD - 28), left + PAD + 28, y + 4, current ? GREEN : TEXT, false);
        }
        extractScrollbar(graphics, entries.size(), listScroll);
    }

    private void icon(GuiGraphicsExtractor graphics, String text, int slot, int y, double mouseX, int index, boolean enabled) {
        int x = rowRight() - ICON * (slot + 1);
        boolean over = mouseX >= x && mouseX < x + ICON;
        graphics.text(font, text, x + (ICON - font.width(text)) / 2, y + 4, !enabled ? 0xFF55595F : over ? 0xFFFFFFFF : DIM, false);
    }

    private void extractResults(GuiGraphicsExtractor graphics, double mouseX, double mouseY) {
        int hovered = rowAt(mouseX, mouseY);
        for (int i = 0; i < rows() && resultScroll + i < results.size(); i++) {
            SongInfo song = results.get(resultScroll + i);
            int y = listTop() + 1 + i * ROW;
            if (resultScroll + i == hovered) {
                graphics.fill(left + PAD, y, rowRight(), y + ROW, HOVER);
            }
            String length = time(song.songTime * 1000L);
            int right = rowRight() - 4 - font.width(length);
            graphics.text(font, length, right, y + 4, DIM, false);
            int x = left + PAD + 6;
            if (song.vip) {
                graphics.text(font, "VIP", x, y + 4, 0xFFE0B040, false);
                x += font.width("VIP") + 4;
            }
            graphics.text(font, fit(title(song), right - 6 - x), x, y + 4, TEXT, false);
        }
        extractScrollbar(graphics, results.size(), resultScroll);
    }

    private void extractScrollbar(GuiGraphicsExtractor graphics, int size, int scroll) {
        if (size <= rows()) {
            return;
        }
        int track = rows() * ROW;
        int bar = Math.max(10, track * rows() / size);
        int y = listTop() + 1 + (track - bar) * scroll / (size - rows());
        graphics.fill(left + WIDTH - PAD - 3, y, left + WIDTH - PAD - 1, y + bar, 0xFF6A6F76);
    }

    private static String title(SongInfo song) {
        return song.artists == null || song.artists.isEmpty() ? song.songName : song.songName + " - " + String.join("/", song.artists);
    }

    private String fit(String text, int room) {
        return font.width(text) <= room ? text : font.plainSubstrByWidth(text, room - font.width("…")) + "…";
    }

    private static String time(long ms) {
        return "%d:%02d".formatted(ms / 60000, ms / 1000 % 60);
    }

    // ---- 位置 ----

    private int listTop() {
        return top + LIST_Y + (searching ? SEARCH_HEIGHT : 0);
    }

    private int rows() {
        return (top + LIST_BOTTOM - listTop() - 1) / ROW;
    }

    private int rowRight() {
        return left + WIDTH - PAD - 4;
    }

    private int barLeft() {
        return left + PAD + 34;
    }

    private int barRight() {
        return left + WIDTH - PAD - 34;
    }

    private boolean overBar(double x, double y) {
        return x >= barLeft() - 4 && x <= barRight() + 4 && y >= top + BAR_Y - 5 && y <= top + BAR_Y + 9;
    }

    private int rowAt(double x, double y) {
        double offset = y - listTop() - 1;
        if (x < left + PAD || x >= rowRight() || offset < 0 || offset >= rows() * ROW) {
            return -1;
        }
        int row = (searching ? resultScroll : listScroll) + (int) (offset / ROW);
        return row < (searching ? results.size() : entries.size()) ? row : -1;
    }

    private void clampScroll() {
        listScroll = Math.clamp(listScroll, 0, Math.max(0, entries.size() - rows()));
        resultScroll = Math.clamp(resultScroll, 0, Math.max(0, results.size() - rows()));
    }

    // ---- 操作 ----

    private double barPart(double x) {
        return Math.clamp((x - barLeft()) / (barRight() - barLeft()), 0, 1);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.isLeftMouse() && overBar(event.x(), event.y()) && state.durationMs() > 0) {
            drag = barPart(event.x());
            return true;
        }
        int row = event.isLeftMouse() ? rowAt(event.x(), event.y()) : -1;
        if (row < 0) {
            return super.mouseClicked(event, doubleClick);
        }
        if (searching) {
            send(Action.ADD, row);
            return true;
        }
        int id = entries.get(row).id();
        int slot = (int) ((rowRight() - event.x()) / ICON);
        switch (slot) {
            case 0 -> send(Action.REMOVE, id);
            case 1 -> send(Action.MOVE_DOWN, id);
            case 2 -> send(Action.MOVE_UP, id);
            default -> send(Action.PLAY, id);
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (drag >= 0) {
            drag = barPart(event.x());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (drag < 0) {
            return super.mouseReleased(event);
        }
        int target = (int) (drag * state.durationMs());
        drag = -1;
        // 先停在松手的位置，等服务器回话，免得滑块跳回去
        state = new PlayerStateMessage(pos, state.current(), state.mode(), state.playing(), state.loading(), state.durationMs(), target);
        stateNanos = System.nanoTime();
        send(Action.SEEK, target);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int step = (int) Math.signum(scrollY);
        if (searching) {
            resultScroll -= step;
        } else {
            listScroll -= step;
        }
        clampScroll();
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (searching && input.isFocused() && event.isConfirmation()) {
            search();
            return true;
        }
        if (!input.isFocused() && minecraft.options.keyInventory.matches(event)) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void tick() {
        super.tick();
        if (clearing && System.nanoTime() - clearUntil >= 0) {
            clearing = false;
            refreshButtons();
        }
    }

    @Override
    public void removed() {
        GeneralConfig.save();
        if (!settings) {
            closed();
        }
    }

    /**
     * 告诉服务器这个人不看了
     */
    void closed() {
        send(Action.CLOSE, 0);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
