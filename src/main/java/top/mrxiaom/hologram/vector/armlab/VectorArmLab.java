package top.mrxiaom.hologram.vector.armlab;

import org.bukkit.Bukkit;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.plugin.java.JavaPlugin;
import top.mrxiaom.hologram.vector.armlab.action.ArmActionProvider;
import top.mrxiaom.hologram.vector.armlab.command.ArmCommands;
import top.mrxiaom.hologram.vector.armlab.config.LabConfig;
import top.mrxiaom.hologram.vector.armlab.scheduler.PlayerTasks;
import top.mrxiaom.hologram.vector.armlab.session.ArmSessions;
import top.mrxiaom.hologram.vector.armlab.skin.ArmSkinService;
import top.mrxiaom.hologram.vector.armlab.skin.LoginSkins;

import java.io.IOException;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.logging.Level;

/** 独立的 VectorDisplays 第一人称手臂示例。 */
public final class VectorArmLab extends JavaPlugin {
    private ArmSessions sessions;
    private LoginSkins loginSkins;

    public ArmSessions actions() { return Objects.requireNonNull(sessions, "插件尚未启用"); }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        var config = new LabConfig(getDataFolder().toPath().resolve("config.yml"));
        try {
            config.reload();
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().log(Level.WARNING, "无法加载 config.yml；暂用默认皮肤来源 skinsrestorer", e);
        }

        var command = Objects.requireNonNull(getCommand("vectorarmlab"), "找不到 /vectorarmlab 命令");
        var tasks = PlayerTasks.create(this);
        var skins = new LoginSkins(getLogger(), config::skinSource, new ArmSkinService());
        var previews = new ArmSessions(this, tasks, skins::current);
        loginSkins = skins;
        sessions = previews;
        ServiceLoader.load(ArmActionProvider.class, getClass().getClassLoader()).forEach(previews::register);
        var manager = Bukkit.getPluginManager();
        manager.registerEvents(skins, this);
        manager.registerEvents(previews, this);
        var commands = new ArmCommands(getLogger(), config, previews);
        command.setExecutor(commands);
        command.setTabCompleter(commands);
        // 也检测启用插件时已在线的玩家及其当前主手道具。
        for (var player : Bukkit.getOnlinePlayers()) {
            tasks.nextTick(player, () -> {
                skins.prefetch(player);
                previews.watch(player);
            });
        }
    }

    @Override
    public void onDisable() {
        if (loginSkins != null) {
            loginSkins.close();
            loginSkins = null;
        }
        if (sessions != null) {
            sessions.close();
            sessions = null;
        }
    }
}
