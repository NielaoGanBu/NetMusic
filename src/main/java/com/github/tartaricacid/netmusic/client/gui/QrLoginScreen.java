package com.github.tartaricacid.netmusic.client.gui;

import com.github.tartaricacid.netmusic.network.message.QrLoginMessage;
import com.github.tartaricacid.netmusic.server.QrLogin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Button;

/**
 * 服主登录音乐账号用的二维码。扫码结果由服务器接收，这个客户端拿不到。
 */
public class QrLoginScreen extends Screen {
    private final String provider;
    private final QrLogin.Code code;
    private String state;

    private QrLoginScreen(QrLoginMessage message) {
        super(Component.translatable("gui.netmusic.login.title", Component.translatable("netmusic.provider." + message.provider())));
        this.provider = message.provider();
        this.code = message.code();
        this.state = message.state();
    }

    public static void onMessage(QrLoginMessage message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (message.size() > 0 && message.size() <= 177 && message.bits().length >= (message.size() * message.size() + 7) / 8) {
            minecraft.gui.setScreen(new QrLoginScreen(message));
        } else if (minecraft.gui.screen() instanceof QrLoginScreen screen && screen.provider.equals(message.provider())) {
            screen.state = message.state();
        }
    }

    @Override
    protected void init() {
        this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> this.onClose())
                .pos(width / 2 - 50, height - 28).size(100, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        super.extractRenderState(graphics);
        int cell = Math.max(1, Math.min(5, (height - 100) / (code.size() + 8)));
        int size = code.size() * cell;
        int margin = 4 * cell;
        int x0 = (width - size) / 2;
        int y0 = 34 + margin;
        graphics.centeredText(font, title, width / 2, 14, 0xFFFFFFFF);
        graphics.fill(x0 - margin, y0 - margin, x0 + size + margin, y0 + size + margin, 0xFFFFFFFF);
        for (int y = 0; y < code.size(); y++) {
            for (int x = 0; x < code.size(); x++) {
                int from = x;
                while (x < code.size() && code.dark(x, y)) {
                    x++;
                }
                if (x > from) {
                    graphics.fill(x0 + from * cell, y0 + y * cell, x0 + x * cell, y0 + (y + 1) * cell, 0xFF000000);
                }
            }
        }
        graphics.centeredText(font, Component.translatable(state), width / 2, y0 + size + margin + 8, 0xFFFFE08A);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
