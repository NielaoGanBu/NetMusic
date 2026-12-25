package com.github.tartaricacid.netmusic.client.gui;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.client.network.ClientNetWorkHandler;
import com.github.tartaricacid.netmusic.inventory.CDBurnerMenu;
import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.github.tartaricacid.netmusic.network.message.BurnerQueryMessage;
import com.github.tartaricacid.netmusic.network.message.BurnerReplyMessage;
import com.github.tartaricacid.netmusic.server.Provider;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import org.apache.commons.lang3.StringUtils;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 输入歌名搜索，或者粘贴网易云 / QQ 音乐的链接。搜索结果盖在背包那一块上面。
 */
public class CDBurnerMenuScreen extends AbstractContainerScreen<CDBurnerMenu> {
    private static final Identifier BG = Identifier.fromNamespaceAndPath(NetMusic.MOD_ID, "textures/gui/cd_burner.png");
    private static final int LIST_X = 6;
    private static final int LIST_Y = 88;
    private static final int LIST_W = 164;
    private static final int ROW_H = 12;
    private static final int ROWS = 6;
    // 关掉再打开时记得上次用的平台
    private static Provider provider = Provider.NETEASE;

    private final Map<Provider, Button> tabs = new EnumMap<>(Provider.class);
    private EditBox textField;
    private Checkbox readOnlyButton;
    private Component tips = Component.empty();
    private boolean waiting;
    private List<ItemMusicCD.SongInfo> results = List.of();
    private int scroll;

    public CDBurnerMenuScreen(CDBurnerMenu screenContainer, Inventory inv, Component titleIn) {
        super(screenContainer, inv, titleIn, 176, 176);
    }

    @Override
    protected void init() {
        super.init();
        String text = textField == null ? "" : textField.getValue();
        boolean focus = textField == null || textField.isFocused();
        boolean readOnly = readOnlyButton != null && readOnlyButton.selected();

        textField = new EditBox(this.font, leftPos + 12, topPos + 18, 126, 16, Component.translatable("gui.netmusic.cd_burner.id.tips"));
        textField.setBordered(false);
        textField.setMaxLength(BurnerQueryMessage.MAX_TEXT);
        textField.setTextColor(0xFFF3EFE0);
        textField.setValue(text);
        this.addRenderableWidget(textField);
        if (focus) {
            this.setInitialFocus(textField);
        }

        readOnlyButton = Checkbox.builder(Component.translatable("gui.netmusic.cd_burner.read_only"), font)
                .pos(leftPos + 66, topPos + 35).maxWidth(76).selected(readOnly).build();
        this.addRenderableWidget(readOnlyButton);
        this.addRenderableWidget(Button.builder(Component.translatable("gui.netmusic.cd_burner.search"), b -> submit(textField.getValue()))
                .pos(leftPos + 7, topPos + 35).size(55, 18).build());

        int x = leftPos;
        for (Provider each : Provider.values()) {
            Button tab = Button.builder(Component.translatable(each.langKey()), b -> select(each))
                    .pos(x, topPos - 20).size(60, 18).build();
            tabs.put(each, tab);
            this.addRenderableWidget(tab);
            x += 62;
        }
    }

    private void select(Provider selected) {
        provider = selected;
        results = List.of();
        tips = Component.empty();
        this.setFocused(textField);
    }

    private void submit(String text) {
        if (waiting) {
            return;
        }
        if (this.getMenu().getInput().getItem().isEmpty()) {
            this.tips = Component.translatable("gui.netmusic.cd_burner.cd_is_empty");
            return;
        }
        if (StringUtils.isBlank(text)) {
            this.tips = Component.translatable("gui.netmusic.cd_burner.no_music_id");
            return;
        }
        waiting = true;
        tips = Component.translatable("gui.netmusic.cd_burner.waiting").withStyle(ChatFormatting.DARK_GRAY);
        ClientNetWorkHandler.sendToServer(new BurnerQueryMessage(provider.id, text.trim(), readOnlyButton.selected()));
    }

    public static void onReply(BurnerReplyMessage message) {
        if (Minecraft.getInstance().gui.screen() instanceof CDBurnerMenuScreen screen) {
            screen.waiting = false;
            screen.results = message.songs();
            screen.scroll = 0;
            if (message.tipKey().isEmpty()) {
                screen.tips = Component.translatable("gui.netmusic.cd_burner.pick").withStyle(ChatFormatting.DARK_GRAY);
            } else {
                boolean done = message.tipKey().equals("gui.netmusic.cd_burner.done");
                screen.tips = Component.translatable(message.tipKey()).withStyle(done ? ChatFormatting.DARK_GREEN : ChatFormatting.DARK_RED);
            }
        }
    }

    private int rowAt(double mouseX, double mouseY) {
        double x = mouseX - leftPos - LIST_X;
        double y = mouseY - topPos - LIST_Y - 5;
        if (results.isEmpty() || x < 0 || x >= LIST_W || y < 0 || y >= ROWS * ROW_H) {
            return -1;
        }
        int row = scroll + (int) (y / ROW_H);
        return row < results.size() ? row : -1;
    }

    private boolean overList(double mouseX, double mouseY) {
        return !results.isEmpty() && mouseX >= leftPos && mouseX < leftPos + imageWidth
                && mouseY >= topPos + LIST_Y && mouseY < topPos + imageHeight;
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics) {
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        super.extractBackground(graphics);
        graphics.blit(GuiPipeline.TEXTURED, BG, leftPos, topPos, 0, 0, imageWidth, imageHeight, 256, 256);
    }

    @Override
    public void extractContents(GuiGraphicsExtractor graphics) {
        super.extractContents(graphics);
        if (textField.getValue().isEmpty()) {
            graphics.text(font, Component.translatable("gui.netmusic.cd_burner.id.tips"), leftPos + 14, topPos + 18, 0xFF8A8A8A, false);
        }
        Button selected = tabs.get(provider);
        graphics.fill(selected.getX() + 1, selected.getY() + selected.getHeight() - 2,
                selected.getX() + selected.getWidth() - 1, selected.getY() + selected.getHeight(), 0xFF6FBF4A);
        graphics.textWithWordWrap(font, tips, leftPos + 8, topPos + 58, 135, 0xFFAA0000, false);
        if (!results.isEmpty()) {
            extractResults(graphics);
        }
    }

    private void extractResults(GuiGraphicsExtractor graphics) {
        graphics.nextStratum();
        int x = leftPos + LIST_X;
        int y = topPos + LIST_Y;
        graphics.fill(x, y, x + LIST_W, topPos + imageHeight - 6, 0xFF1E1E1E);
        Minecraft minecraft = Minecraft.getInstance();
        int hovered = rowAt(minecraft.mouseHandler.getScaledXPos(minecraft.getWindow()), minecraft.mouseHandler.getScaledYPos(minecraft.getWindow()));
        for (int i = 0; i < ROWS && scroll + i < results.size(); i++) {
            int index = scroll + i;
            int rowY = y + 5 + i * ROW_H;
            if (index == hovered) {
                graphics.fill(x, rowY, x + LIST_W, rowY + ROW_H, 0xFF3D4F3A);
            }
            ItemMusicCD.SongInfo song = results.get(index);
            String time = "%d:%02d".formatted(song.songTime / 60, song.songTime % 60);
            int timeX = x + LIST_W - 6 - font.width(time);
            graphics.text(font, time, timeX, rowY + 2, 0xFF9A9A9A, false);
            int nameX = x + 4;
            if (song.vip) {
                graphics.text(font, "VIP", nameX, rowY + 2, 0xFFE0B040, false);
                nameX += font.width("VIP") + 4;
            }
            String title = song.artists.isEmpty() ? song.songName : song.songName + " - " + String.join("/", song.artists);
            int room = timeX - 6 - nameX;
            if (font.width(title) > room) {
                title = font.plainSubstrByWidth(title, room - font.width("…")) + "…";
            }
            graphics.text(font, title, nameX, rowY + 2, 0xFFF0F0F0, false);
        }
        if (results.size() > ROWS) {
            int track = ROWS * ROW_H;
            int bar = Math.max(8, track * ROWS / results.size());
            int barY = y + 5 + (track - bar) * scroll / (results.size() - ROWS);
            graphics.fill(x + LIST_W - 3, barY, x + LIST_W - 1, barY + bar, 0xFF8A8A8A);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (overList(mouseX, mouseY)) {
            scroll = Math.clamp(scroll - (int) Math.signum(scrollY), 0, Math.max(0, results.size() - ROWS));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (overList(event.x(), event.y())) {
            int row = rowAt(event.x(), event.y());
            if (row >= 0) {
                submit(results.get(row).songUrl);
            }
            // 列表盖住了背包，点击不能漏到下面的格子
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        return this.textField.isFocused() && this.textField.charTyped(event) || super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isEscape() && !results.isEmpty()) {
            results = List.of();
            tips = Component.empty();
            return true;
        }
        if (textField.isFocused() && !event.isEscape()) {
            if (event.isConfirmation()) {
                submit(textField.getValue());
            } else {
                textField.keyPressed(event);
            }
            // 打字时 E 键不能关掉界面，数字键也不能换物品
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    protected void insertText(String text, boolean overwrite) {
        if (overwrite) {
            this.textField.setValue(text);
        } else {
            this.textField.insertText(text);
        }
    }
}
