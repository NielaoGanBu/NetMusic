package com.github.tartaricacid.netmusic.client.init;

import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import com.github.tartaricacid.netmusic.client.gui.CDBurnerMenuScreen;
import com.github.tartaricacid.netmusic.client.gui.ComputerMenuScreen;
import com.github.tartaricacid.netmusic.inventory.CDBurnerMenu;
import com.github.tartaricacid.netmusic.inventory.ComputerMenu;
import net.minecraft.client.gui.screens.MenuScreens;

public class InitContainerGui {
    public static void init() {
        register(CDBurnerMenu.TYPE, CDBurnerMenuScreen::new);
        register(ComputerMenu.TYPE, ComputerMenuScreen::new);
    }

    private static <M extends AbstractContainerMenu, U extends Screen & MenuAccess<M>> void register(
            MenuType<M> type, MenuScreens.ScreenConstructor<M, U> constructor) {
        // 26.4 起界面也是注册表，编号要和菜单类型一致
        Registry.register(BuiltInClientRegistries.MENU_SCREEN, BuiltInRegistries.MENU.getKey(type), constructor);
    }
}
