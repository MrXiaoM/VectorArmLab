package top.mrxiaom.hologram.vector.armlab.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.inventory.MainHand;
import org.jetbrains.annotations.NotNull;
import top.mrxiaom.hologram.vector.armlab.config.LabConfig;
import top.mrxiaom.hologram.vector.armlab.item.ArmBlocker;
import top.mrxiaom.hologram.vector.armlab.session.ArmSessions;
import top.mrxiaom.hologram.vector.armlab.skin.ArmPixels;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkin;
import top.mrxiaom.hologram.vector.armlab.skin.LoginSkins;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ArmCommands implements TabExecutor {
    public static final String USE = "vectorarmlab.use";
    public static final String RELOAD = "vectorarmlab.reload";

    private static final List<String> PREVIEW_ACTIONS = List.of("give", "show", "rifle", "aim", "swing", "hide");
    private static final List<String> ITEMS = List.of("arm", "rifle");
    private static final List<String> AIM_MODES = List.of("hold", "toggle");
    private static final List<String> SIDES = List.of("main", "right", "left");
    private static final List<String> PREVIEWS = List.of("skin", "test-classic", "test-slim");
    private static final String[] USAGE = {
            "/varm give <arm|rifle> — 领取演示道具；主手拿起 rifle 时自动展示",
            "/varm show [main|right|left] [skin|test-classic|test-slim] — 显示单臂",
            "/varm rifle [skin|test-classic|test-slim] — 选择双手演示的皮肤或诊断图案",
            "/varm aim <hold|toggle> — 切换瞄准方式",
            "/varm swing — 预览动作；/varm hide — 清除展示"
    };

    private final Logger logger;
    private final LabConfig config;
    private final ArmSessions sessions;
    private final LoginSkins skins;

    public ArmCommands(Logger logger, LabConfig config, ArmSessions sessions, LoginSkins skins) {
        this.logger = logger;
        this.config = config;
        this.sessions = sessions;
        this.skins = skins;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label,
                             @NotNull String[] args) {
        String action = word(args, 0, "help");
        if (action.equals("reload")) {
            reload(sender, args);
        } else if (action.equals("help")) {
            help(sender);
        } else if (!sender.hasPermission(USE)) {
            sender.sendMessage("没有权限：" + USE);
        } else if (!(sender instanceof Player player)) {
            sender.sendMessage("预览命令只能由游戏内玩家执行");
        } else {
            preview(player, action, args);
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

    private void preview(Player player, String action, String[] args) {
        switch (action) {
            case "hide" -> {
                if (args.length != 1) { help(player); return; }
                sessions.hide(player);
                player.sendMessage("已移除你的手臂预览");
            }
            case "swing" -> {
                if (args.length != 1) { help(player); return; }
                if (!sessions.swing(player)) player.sendMessage("当前没有启用第一人称手臂预览。");
            }
            case "aim" -> {
                var mode = word(args, 1, "");
                if (args.length != 2 || !AIM_MODES.contains(mode)) {
                    player.sendMessage("用法：/varm aim <hold|toggle>");
                    return;
                }
                boolean toggle = mode.equals("toggle");
                if (!sessions.setToggleAim(player, toggle)) {
                    player.sendMessage("请在主手拿起双手演示道具、清空副手，等展示就绪后重试。");
                    return;
                }
                player.sendMessage(toggle ? "瞄准模式：单击切换；长按不会重复切换。" : "瞄准模式：按住瞄准，松手后归位。");
            }
            case "give" -> {
                var item = word(args, 1, "");
                if (args.length != 2 || !ITEMS.contains(item)) { help(player); return; }
                boolean rifle = item.equals("rifle");
                if (supported(player, rifle)) ArmBlocker.give(player, rifle, logger);
            }
            case "show", "rifle" -> show(player, action.equals("rifle"), args);
            default -> help(player);
        }
    }

    private void show(Player player, boolean rifle, String[] args) {
        var sideArg = rifle ? "main" : word(args, 1, "main");
        var skinArg = word(args, rifle ? 1 : 2, "skin");
        if (args.length > (rifle ? 2 : 3) || !SIDES.contains(sideArg) || !PREVIEWS.contains(skinArg)) {
            help(player);
            return;
        }
        if (!supported(player, rifle)) return;
        var side = sideArg.equals("left") || (sideArg.equals("main") && player.getMainHand() == MainHand.LEFT)
                ? ArmPixels.Side.LEFT : ArmPixels.Side.RIGHT;
        boolean follow = skinArg.equals("skin");
        var skin = follow ? skins.current(player)
                : ArmSkin.pattern(skinArg.equals("test-slim") ? ArmPixels.Model.SLIM : ArmPixels.Model.CLASSIC);
        sessions.show(player, rifle, side, skin, follow);
    }

    private static boolean supported(Player player, boolean rifle) {
        var reason = ArmSessions.unsupportedReason();
        if (reason == null && rifle && !ArmBlocker.supportsRifleControl()) {
            reason = "当前服务端 API 无法识别演示道具的持用组件，不能启用双手演示；重复领取不会解决。";
        }
        if (reason != null) player.sendMessage(reason);
        return reason == null;
    }

    private static void help(CommandSender sender) {
        boolean use = sender.hasPermission(USE);
        boolean reload = sender.hasPermission(RELOAD);
        if (use) sender.sendMessage(USAGE);
        if (reload) sender.sendMessage("/varm reload — 重载配置，不影响已入服的玩家");
        if (!use && !reload) sender.sendMessage("没有权限使用 VectorArmLab 命令");
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                               @NotNull String alias, @NotNull String[] args) {
        var use = sender.hasPermission(USE);
        var reload = sender.hasPermission(RELOAD);
        if (args.length == 1) {
            var actions = new ArrayList<String>();
            if (use && sender instanceof Player) actions.addAll(PREVIEW_ACTIONS);
            if (reload) actions.add("reload");
            if (use || reload) actions.add("help");
            return prefix(actions, args[0]);
        }
        if (!use || !(sender instanceof Player)) return List.of();
        String action = word(args, 0, "");
        if (args.length == 2) return prefix(switch (action) {
            case "give" -> ITEMS;
            case "aim" -> AIM_MODES;
            case "show" -> SIDES;
            case "rifle" -> PREVIEWS;
            default -> List.of();
        }, args[1]);
        if (args.length == 3 && action.equals("show")) return prefix(PREVIEWS, args[2]);
        return List.of();
    }

    private static List<String> prefix(List<String> values, String prefix) {
        String start = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(it -> it.startsWith(start)).toList();
    }

    private static String word(String[] args, int i, String fallback) {
        return i < args.length ? args[i].toLowerCase(Locale.ROOT) : fallback;
    }
}
