package top.mrxiaom.hologram.vector.armlab.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import top.mrxiaom.hologram.vector.armlab.config.LabConfig;
import top.mrxiaom.hologram.vector.armlab.session.ArmSessions;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

/** 只保留公共命令、权限和分发；动作命令和补全来自同一份注册表。 */
public final class ArmCommands implements TabExecutor {
    public static final String USE = "vectorarmlab.use";
    public static final String RELOAD = "vectorarmlab.reload";
    private final Logger logger;
    private final LabConfig config;
    private final ArmSessions sessions;

    public ArmCommands(Logger logger, LabConfig config, ArmSessions sessions) {
        this.logger = logger;
        this.config = config;
        this.sessions = sessions;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label,
                             @NotNull String[] args) {
        var words = words(args);
        String action = words.isEmpty() ? "help" : words.get(0);
        if (action.equals("reload")) reload(sender, args);
        else if (action.equals("help")) help(sender);
        else if (!sender.hasPermission(USE)) sender.sendMessage("没有权限：" + USE);
        else if (!(sender instanceof Player player)) sender.sendMessage("预览命令只能由游戏内玩家执行");
        else if (action.equals("hide") && args.length == 1) {
            sessions.hide(player);
            player.sendMessage("已移除你的手臂预览");
        } else if (action.equals("swing") && args.length == 1) {
            if (!sessions.swing(player)) player.sendMessage("当前没有可以挥动的展示。");
        } else {
            for (var provider : sessions.providers()) {
                try {
                    if (provider.command(sessions, player, words)) return true;
                } catch (RuntimeException e) {
                    logger.log(Level.WARNING, "动作命令失败：" + provider.id(), e);
                    player.sendMessage("动作命令执行失败，请检查服务端日志。");
                    return true;
                }
            }
            help(sender);
        }
        return true;
    }

    private void reload(CommandSender sender, String[] args) {
        if (!sender.hasPermission(RELOAD)) {
            sender.sendMessage("没有权限：" + RELOAD);
            return;
        }
        if (args.length != 1) {
            sender.sendMessage("用法：/varm reload");
            return;
        }
        try {
            var source = config.reload();
            sender.sendMessage("已重载 VectorArmLab 配置。下次入服的皮肤来源：" + source.key() + "。现有会话不变。");
        } catch (IOException | InvalidConfigurationException e) {
            sender.sendMessage("重载失败，已保留原配置（skin-source: " + config.skinSource().key() + "）。请检查 config.yml 和服务端日志。");
            logger.log(Level.WARNING, "无法重载 VectorArmLab 的 config.yml", e);
        }
    }

    private void help(CommandSender sender) {
        if (sender.hasPermission(USE)) {
            for (var provider : sessions.providers()) provider.help().forEach(sender::sendMessage);
            sender.sendMessage("/varm swing — 预览动作；/varm hide — 清除展示");
        }
        if (sender.hasPermission(RELOAD)) sender.sendMessage("/varm reload — 重载配置，不影响已入服的玩家");
        else if (!sender.hasPermission(USE)) sender.sendMessage("没有权限使用 VectorArmLab 命令");
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                               @NotNull String alias, @NotNull String[] args) {
        if (args.length == 0) return List.of();
        var words = words(args);
        var options = new LinkedHashSet<String>();
        if (sender.hasPermission(USE) && sender instanceof Player) {
            for (var provider : sessions.providers()) options.addAll(provider.complete(words));
            if (args.length == 1) options.addAll(List.of("swing", "hide"));
        }
        if (args.length == 1) {
            if (sender.hasPermission(RELOAD)) options.add("reload");
            if (sender.hasPermission(USE) || sender.hasPermission(RELOAD)) options.add("help");
        }
        return options.stream().filter(it -> it.startsWith(words.get(words.size() - 1))).toList();
    }

    private static List<String> words(String[] args) {
        return Arrays.stream(args).map(it -> it.toLowerCase(Locale.ROOT)).toList();
    }
}
