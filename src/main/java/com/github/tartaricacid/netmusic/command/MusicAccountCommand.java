package com.github.tartaricacid.netmusic.command;

import com.github.tartaricacid.netmusic.NetMusic;
import com.github.tartaricacid.netmusic.network.NetworkHandler;
import com.github.tartaricacid.netmusic.network.message.QrLoginMessage;
import com.github.tartaricacid.netmusic.server.AccountStore;
import com.github.tartaricacid.netmusic.server.MusicService;
import com.github.tartaricacid.netmusic.server.Provider;
import com.github.tartaricacid.netmusic.server.QqApi;
import com.github.tartaricacid.netmusic.server.QrLogin;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

import java.io.IOException;

/**
 * 服主管理服务器的音乐账号：
 * /netmusic login 163|qq|wechat [玩家]（wechat 是用微信登录 QQ 音乐），/netmusic logout 163|qq，/netmusic account [reload|renew]
 */
final class MusicAccountCommand {
    private MusicAccountCommand() {
    }

    private static LiteralArgumentBuilder<CommandSourceStack> admin(String name) {
        return Commands.literal(name).requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS));
    }

    static LiteralArgumentBuilder<CommandSourceStack> login() {
        LiteralArgumentBuilder<CommandSourceStack> login = admin("login");
        for (QrLogin.Method method : QrLogin.Method.values()) {
            login.then(Commands.literal(method.id)
                    .executes(context -> login(context.getSource(), method, context.getSource().getPlayer()))
                    .then(Commands.argument("player", EntityArgument.player())
                            .executes(context -> login(context.getSource(), method, EntityArgument.getPlayer(context, "player")))));
        }
        return login;
    }

    private static int login(CommandSourceStack source, QrLogin.Method method, @Nullable ServerPlayer player) {
        Util.nonCriticalIoPool().execute(() -> {
            try {
                QrLogin.Code code = QrLogin.start(method, state -> source.getServer().execute(() -> {
                    if (player != null && !player.hasDisconnected()) {
                        NetworkHandler.sendToClientPlayer(new QrLoginMessage(method.provider.id, method.hint(state), 0, new byte[0]), player);
                    }
                    NetMusic.LOGGER.info("Music account login ({}): {}", method.id, state);
                    if (state.finished()) {
                        source.sendSuccess(() -> Component.translatable(method.hint(state)), false);
                    }
                }));
                source.getServer().execute(() -> {
                    if (player != null) {
                        NetworkHandler.sendToClientPlayer(new QrLoginMessage(method.provider.id, method.hint(QrLogin.State.WAITING), code.size(), code.bits()), player);
                        source.sendSuccess(() -> Component.translatable("command.netmusic.login.sent", player.getDisplayName()), false);
                    } else {
                        source.sendSuccess(() -> Component.literal(code.toText()), false);
                    }
                });
            } catch (IOException | RuntimeException e) {
                NetMusic.LOGGER.warn("Could not start the music login: {}", e.getClass().getSimpleName());
                source.getServer().execute(() -> source.sendFailure(Component.translatable("command.netmusic.login.fail")));
            }
        });
        return Command.SINGLE_SUCCESS;
    }

    static LiteralArgumentBuilder<CommandSourceStack> logout() {
        LiteralArgumentBuilder<CommandSourceStack> logout = admin("logout");
        for (Provider provider : Provider.values()) {
            logout.then(Commands.literal(provider.id).executes(context -> {
                try {
                    boolean had = AccountStore.remove(provider);
                    context.getSource().sendSuccess(() -> Component.translatable(
                            had ? "command.netmusic.logout.ok" : "command.netmusic.account.none", Component.translatable(provider.langKey())), false);
                } catch (IOException e) {
                    context.getSource().sendFailure(Component.translatable("command.netmusic.login.fail"));
                }
                return Command.SINGLE_SUCCESS;
            }));
        }
        return logout;
    }

    /**
     * QQ 音乐快到期又续不上时，管理的人一进服就能看到
     */
    static void remindOnJoin() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.getPlayer();
            if (QqApi.needsAttention() && Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS).test(player.createCommandSourceStack())) {
                player.sendSystemMessage(Component.translatable("message.netmusic.server.qq_expiring").withStyle(ChatFormatting.YELLOW));
            }
        });
    }

    static LiteralArgumentBuilder<CommandSourceStack> status() {
        return admin("account").executes(context -> report(context.getSource()))
                // 账号文件在外面改过以后重新读，不用重启
                .then(Commands.literal("reload").executes(context -> {
                    AccountStore.load();
                    return report(context.getSource());
                }))
                .then(Commands.literal("renew").executes(context -> {
                    CommandSourceStack source = context.getSource();
                    MusicService.renewQq().whenCompleteAsync((renewed, error) -> {
                        if (error != null || !renewed) {
                            source.sendFailure(Component.translatable("command.netmusic.account.renew_fail"));
                        }
                        report(source);
                    }, source.getServer());
                    return Command.SINGLE_SUCCESS;
                }));
    }

    private static int report(CommandSourceStack source) {
            for (Provider provider : Provider.values()) {
                MusicService.status(provider).whenCompleteAsync((status, error) -> {
                    if (error != null) {
                        source.sendFailure(Component.translatable(MusicService.reason(error)));
                    } else {
                        source.sendSuccess(() -> Component.translatable(status[0], Component.translatable(provider.langKey()), status[1])
                                .withStyle(status[0].endsWith("ok") ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
                    }
                }, source.getServer());
            }
            return Command.SINGLE_SUCCESS;
    }
}
